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
package org.stressframework.results;

import java.io.BufferedWriter;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.GZIPOutputStream;

import org.stressframework.util.TimeUtils;

/**
 * Writes every operation of a run to a gzipped CSV file, for analysis
 * afterwards (pandas, DuckDB, a spreadsheet...):
 *
 * <pre>
 * time,thread,test,operation,result,service_ms,response_ms,info
 * 2026-12-17T12:23:05.123,3,crud-mix.xml,mongo-mix.read,PASS,0.064,,
 * </pre>
 *
 * <p>{@code time} is when the operation started; {@code response_ms} is only
 * set for rate-paced operations (measured from the scheduled start);
 * {@code result} is PASS, FAIL or SKIPPED (operations a thread skipped
 * because it fell behind, counted in {@code info}).
 *
 * <p>Test threads only queue a small record; a background thread formats and
 * writes it, so logging does not slow the load down. The stream is flushed
 * every second, so a run that is killed still leaves readable data.
 */
public final class OperationLog {

  public static final String HEADER = "time,thread,test,operation,result,service_ms,response_ms,info";

  private static final int QUEUE_SIZE = 65_536;
  private static final Row END = new Row(0, null, null, null, null, 0, 0, null);

  private final Path file;
  private final BlockingQueue<Row> queue = new ArrayBlockingQueue<>(QUEUE_SIZE);
  private final AtomicLong written = new AtomicLong();
  private final Writer out;
  private final Thread writer;
  private volatile boolean closed;

  private static final class Row {
    final long startMillis;
    final String thread;
    final String test;
    final String operation;
    final String result;
    final long serviceNanos;
    final long responseNanos;
    final String info;

    Row(long startMillis, String thread, String test, String operation, String result,
        long serviceNanos, long responseNanos, String info) {
      this.startMillis = startMillis;
      this.thread = thread;
      this.test = test;
      this.operation = operation;
      this.result = result;
      this.serviceNanos = serviceNanos;
      this.responseNanos = responseNanos;
      this.info = info;
    }
  }

  OperationLog(Path file) throws IOException {
    this.file = file;
    // syncFlush: each flush makes everything written so far decodable
    this.out = new BufferedWriter(new OutputStreamWriter(
        new GZIPOutputStream(new FileOutputStream(file.toFile()), 65_536, true), StandardCharsets.UTF_8), 65_536);
    out.write(HEADER);
    out.write('\n');
    writer = new Thread(this::drain, "operation-log");
    writer.setDaemon(true);
    writer.start();
  }

  public Path getFile() {
    return file;
  }

  /** Rows written so far. */
  public long getWritten() {
    return written.get();
  }

  /**
   * Queues one operation. Blocks only if the writer is far behind.
   *
   * @param responseNanos time from the scheduled start, or negative when not rate-paced
   */
  void log(long startMillis, String thread, String test, String operation, String result,
           long serviceNanos, long responseNanos, String info) {
    if (closed) {
      return;
    }
    try {
      queue.put(new Row(startMillis, thread, test, operation, result, serviceNanos, responseNanos, info));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private void drain() {
    long lastFlush = System.currentTimeMillis();
    try {
      while (true) {
        Row r = queue.poll(200, TimeUnit.MILLISECONDS);
        if (r == END) {
          break;
        }
        if (r != null) {
          write(r);
        }
        long now = System.currentTimeMillis();
        if (now - lastFlush >= 1_000) {
          out.flush();
          lastFlush = now;
        }
      }
      out.close();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (IOException e) {
      System.err.println("operation log failed: " + file + " - " + e.getMessage());
    }
  }

  private void write(Row r) throws IOException {
    StringBuilder sb = new StringBuilder(128);
    sb.append(TimeUtils.isoTimestamp(r.startMillis)).append(',')
        .append(Csv.field(r.thread)).append(',')
        .append(Csv.field(r.test)).append(',')
        .append(Csv.field(r.operation)).append(',')
        .append(r.result).append(',');
    if (r.serviceNanos >= 0) {
      sb.append(Csv.millis(r.serviceNanos));
    }
    sb.append(',');
    if (r.responseNanos >= 0) {
      sb.append(Csv.millis(r.responseNanos));
    }
    sb.append(',').append(Csv.field(r.info)).append('\n');
    out.write(sb.toString());
    written.incrementAndGet();
  }

  /** Writes everything queued and closes the file. */
  void close() {
    if (closed) {
      return;
    }
    closed = true;
    try {
      queue.put(END);
      writer.join(30_000);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
