/*
 * Copyright 2003-2026 Larry Ratcliff
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use
 * this file except in compliance with the License. You may obtain a copy of the
 * License at http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed
 * under the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR
 * CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */
package org.stressframework.db.mongodb;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

import org.bson.BsonBinaryReader;
import org.bson.BsonType;
import org.bson.Document;
import org.bson.codecs.DecoderContext;
import org.bson.codecs.DocumentCodec;
import org.bson.json.JsonReader;

/**
 * Reads documents from every data file in a directory, for
 * {@link MongoLoadTester}. One source is shared by all loader threads with
 * the same settings, so each file is loaded once and the threads split the
 * work batch by batch.
 *
 * <ul>
 *   <li>{@code .json}: one document, a JSON array of documents, or one
 *       document per line (mongoexport's default)</li>
 *   <li>{@code .jsonl}, {@code .ndjson}: one document per line</li>
 *   <li>{@code .bson}: concatenated BSON documents (mongodump's format)</li>
 *   <li>any of these gzipped ({@code .json.gz}, {@code .bson.gz}, ...)</li>
 * </ul>
 *
 * MongoDB Extended JSON ({@code {"$oid": ...}}, {@code {"$date": ...}}) is
 * understood. mongodump's {@code *.metadata.json} files are skipped. Files
 * are read in name order.
 */
final class MongoDocumentSource {

  private static final Map<String, MongoDocumentSource> SHARED = new ConcurrentHashMap<>();
  private static final DocumentCodec CODEC = new DocumentCodec();
  private static final DecoderContext CONTEXT = DecoderContext.builder().build();

  private final Path directory;
  private final Deque<Path> files;
  private final int fileCount;
  private DocumentReader current;
  private Path currentFile;
  private long documents;
  private int filesDone;
  private int users;

  MongoDocumentSource(Path directory, String pattern, boolean recursive) throws IOException {
    this.directory = directory;
    if (!Files.isDirectory(directory)) {
      throw new IllegalArgumentException("load directory not found: " + directory);
    }
    PathMatcher matcher = pattern == null || pattern.trim().isEmpty()
        ? null : FileSystems.getDefault().getPathMatcher("glob:" + pattern.trim());
    try (Stream<Path> walk = Files.walk(directory, recursive ? Integer.MAX_VALUE : 1)) {
      List<Path> list = walk.filter(Files::isRegularFile)
          .filter(p -> isDataFile(p.getFileName().toString()))
          .filter(p -> matcher == null || matcher.matches(p.getFileName()))
          .sorted()
          .collect(Collectors.toList());
      files = new ArrayDeque<>(list);
      fileCount = list.size();
    }
    if (fileCount == 0) {
      throw new IllegalArgumentException("no .json, .jsonl, .ndjson or .bson files (optionally .gz) in " + directory
          + (pattern == null ? "" : " matching " + pattern));
    }
  }

  /** The source shared by loaders with the same directory, pattern and recursion. */
  static MongoDocumentSource shared(String directory, String pattern, boolean recursive) throws IOException {
    Path dir = Paths.get(directory).toAbsolutePath().normalize();
    String key = dir + "|" + pattern + "|" + recursive;
    try {
      return SHARED.computeIfAbsent(key, k -> {
        try {
          return new MongoDocumentSource(dir, pattern, recursive);
        } catch (IOException e) {
          throw new java.io.UncheckedIOException(e);
        }
      });
    } catch (java.io.UncheckedIOException e) {
      throw e.getCause();
    }
  }

  /** Forgets shared sources (for tests). */
  static void resetAll() {
    SHARED.clear();
  }

  static boolean isDataFile(String name) {
    String n = name.toLowerCase(Locale.ROOT);
    if (n.endsWith(".gz")) {
      n = n.substring(0, n.length() - 3);
    }
    if (n.endsWith(".metadata.json")) {
      return false;
    }
    return n.endsWith(".json") || n.endsWith(".jsonl") || n.endsWith(".ndjson") || n.endsWith(".bson");
  }

  synchronized void join() {
    users++;
  }

  /** Called by a loader when it finishes; the last one closes any open file. */
  synchronized void leave() {
    if (--users <= 0) {
      closeCurrent();
    }
  }

  /** Up to {@code max} more documents; an empty list when every file has been read. */
  synchronized List<Document> next(int max) throws IOException {
    List<Document> out = new ArrayList<>(max);
    while (out.size() < max) {
      if (current == null) {
        Path next = files.poll();
        if (next == null) {
          break;
        }
        currentFile = next;
        current = open(next);
      }
      Document d;
      try {
        d = current.next();
      } catch (RuntimeException e) {
        throw new IOException("bad document in " + currentFile + " after " + current.count + " documents: "
            + e.getMessage(), e);
      }
      if (d == null) {
        closeCurrent();
        filesDone++;
        continue;
      }
      out.add(d);
      documents++;
    }
    return out;
  }

  synchronized long getDocuments() {
    return documents;
  }

  synchronized int getFilesDone() {
    return filesDone;
  }

  int getFileCount() {
    return fileCount;
  }

  Path getDirectory() {
    return directory;
  }

  private void closeCurrent() {
    if (current != null) {
      try {
        current.close();
      } catch (IOException ignored) {
        // read-only file
      }
      current = null;
    }
  }

  // --------------------------------------------------------------- readers

  static DocumentReader open(Path file) throws IOException {
    String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
    InputStream in = new BufferedInputStream(Files.newInputStream(file), 1 << 16);
    if (name.endsWith(".gz")) {
      in = new BufferedInputStream(new GZIPInputStream(in, 1 << 16), 1 << 16);
      name = name.substring(0, name.length() - 3);
    }
    if (name.endsWith(".bson")) {
      return new BsonFileReader(in);
    }
    PushbackReader text = new PushbackReader(new InputStreamReader(in, StandardCharsets.UTF_8), 1);
    if (name.endsWith(".json")) {
      int first = skipWhitespace(text);
      if (first == '[') {
        return new JsonArrayReader(text);
      }
      if (first != -1) {
        text.unread(first);
      }
    }
    return new JsonLinesReader(new BufferedReader(text));
  }

  private static int skipWhitespace(PushbackReader r) throws IOException {
    int c = r.read();
    if (c == 0xFEFF) {
      c = r.read();
    }
    while (c != -1 && Character.isWhitespace(c)) {
      c = r.read();
    }
    return c;
  }

  /** Reads documents one at a time; {@link #next} returns null at the end. */
  abstract static class DocumentReader implements Closeable {
    long count;

    final Document next() throws IOException {
      Document d = read();
      if (d != null) {
        count++;
      }
      return d;
    }

    abstract Document read() throws IOException;
  }

  /** mongodump output: each document starts with its little-endian int32 length. */
  static final class BsonFileReader extends DocumentReader {
    private final DataInputStream in;

    BsonFileReader(InputStream in) {
      this.in = new DataInputStream(in);
    }

    @Override
    Document read() throws IOException {
      byte[] lengthBytes = new byte[4];
      int got = in.read(lengthBytes, 0, 4);
      if (got <= 0) {
        return null;
      }
      if (got < 4) {
        in.readFully(lengthBytes, got, 4 - got);
      }
      int length = ByteBuffer.wrap(lengthBytes).order(ByteOrder.LITTLE_ENDIAN).getInt();
      if (length < 5 || length > 64 * 1024 * 1024) {
        throw new IOException("not a BSON document (length " + length + ")");
      }
      byte[] doc = new byte[length];
      System.arraycopy(lengthBytes, 0, doc, 0, 4);
      try {
        in.readFully(doc, 4, length - 4);
      } catch (EOFException e) {
        throw new IOException("truncated BSON document at the end of the file", e);
      }
      try (BsonBinaryReader reader = new BsonBinaryReader(ByteBuffer.wrap(doc))) {
        return CODEC.decode(reader, CONTEXT);
      }
    }

    @Override
    public void close() throws IOException {
      in.close();
    }
  }

  /**
   * One document per line. A file that is a single pretty-printed document
   * is read whole instead.
   */
  static final class JsonLinesReader extends DocumentReader {
    private final BufferedReader in;
    private boolean first = true;

    JsonLinesReader(BufferedReader in) {
      this.in = in;
    }

    @Override
    Document read() throws IOException {
      String line;
      do {
        line = in.readLine();
        if (line == null) {
          return null;
        }
        line = line.trim();
      } while (line.isEmpty());
      if (first) {
        first = false;
        if (!line.endsWith("}")) {
          // a pretty-printed single document: read the rest
          StringBuilder sb = new StringBuilder(line);
          String rest;
          while ((rest = in.readLine()) != null) {
            sb.append('\n').append(rest);
          }
          return Document.parse(sb.toString());
        }
      }
      return Document.parse(line);
    }

    @Override
    public void close() throws IOException {
      in.close();
    }
  }

  /** A JSON array of documents, streamed one document at a time. */
  static final class JsonArrayReader extends DocumentReader {
    private final PushbackReader in;
    private final JsonReader json;
    private boolean done;

    JsonArrayReader(PushbackReader in) throws IOException {
      this.in = in;
      in.unread('[');
      this.json = new JsonReader(in);
      json.readStartArray();
    }

    @Override
    Document read() {
      if (done) {
        return null;
      }
      BsonType type = json.readBsonType();
      if (type == BsonType.END_OF_DOCUMENT) {
        json.readEndArray();
        done = true;
        return null;
      }
      if (type != BsonType.DOCUMENT) {
        throw new IllegalArgumentException("the array holds a " + type + ", not documents");
      }
      return CODEC.decode(json, CONTEXT);
    }

    @Override
    public void close() throws IOException {
      in.close();
    }
  }
}
