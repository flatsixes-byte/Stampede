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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.mongodb.MongoBulkWriteException;
import com.mongodb.MongoWriteException;
import com.mongodb.bulk.BulkWriteError;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.InsertManyOptions;
import com.mongodb.client.model.InsertOneOptions;
import org.bson.Document;
import org.bson.RawBsonDocument;
import org.bson.codecs.DocumentCodec;

import org.stressframework.db.DatabaseStats;
import org.stressframework.db.ErrorCategory;
import org.stressframework.db.LoadTester;
import org.stressframework.util.PathExpander;

/**
 * Loads documents into MongoDB: generated from {@code <record>} (like
 * {@code LoadTester}), or read from every data file in a directory.
 *
 * <pre>
 * &lt;stresstest&gt;
 *   &lt;testtype&gt;MongoLoadTester&lt;/testtype&gt;
 *   &lt;connection&gt;&lt;uri&gt;mongodb://localhost:27017&lt;/uri&gt;&lt;database&gt;shop&lt;/database&gt;&lt;/connection&gt;
 *   &lt;target&gt;orders&lt;/target&gt;
 *   &lt;batchsize&gt;1000&lt;/batchsize&gt;
 *   &lt;parameters&gt;
 *     &lt;param name="load-directory"&gt;/data/export&lt;/param&gt;   &lt;!-- omit to generate from &lt;record&gt; --&gt;
 *     &lt;param name="ordered"&gt;false&lt;/param&gt;
 *     &lt;param name="write-concern"&gt;majority&lt;/param&gt;
 *   &lt;/parameters&gt;
 *   &lt;query-generation&gt;&lt;output&gt;generated-queries.xml&lt;/output&gt;&lt;/query-generation&gt;
 * &lt;/stresstest&gt;
 * </pre>
 *
 * <p><b>Directory loading</b> ({@code load-directory}): reads
 * {@code .json} (a document, an array, or one per line), {@code .jsonl},
 * {@code .ndjson} and {@code .bson} (mongodump) files, gzipped or not, in
 * name order; see {@link MongoDocumentSource}. All loader threads share the
 * files and load each document once; the run ends when every file has been
 * read (or after {@code max-batches} batches). {@code file-pattern} (a glob
 * such as {@code orders-*.json}) and {@code recursive} (default false)
 * choose the files.
 *
 * <p><b>Parameters:</b> {@code insert-mode} {@code many} (one insertMany per
 * batch, the default) or {@code one} (an insertOne per document, to measure
 * per-document round trips); {@code ordered} (default false: the server
 * keeps inserting past a failed document, and the failures are counted by
 * category, e.g. DUPLICATE_KEY); {@code bypass-document-validation};
 * {@code measure-bytes} (report MB/s, measured from the BSON size);
 * {@code write-concern} and {@code journal}.
 *
 * <p>The adapter defaults to {@code mongodb}.
 */
public class MongoLoadTester extends LoadTester {

  public static final String TEST_TYPE = "MongoLoadTester";

  private MongoTestSupport support;
  private String directory;
  private MongoDocumentSource source;
  private boolean many;
  private boolean ordered;
  private Boolean bypassValidation;
  private boolean measureBytes;
  private long bytes;
  private long failedDocuments;
  private final DocumentCodec codec = new DocumentCodec();

  @Override
  public String getTestType() {
    return TEST_TYPE;
  }

  @Override
  protected String defaultAdapterName() {
    return MongoDbAdapter.NAME;
  }

  private String loadDirectory() {
    String d = testData.getElementText("load-directory");
    if (d == null) {
      d = testData.getParameter("load-directory");
    }
    return d == null || d.trim().isEmpty() ? null : PathExpander.expand(d.trim());
  }

  @Override
  public void runTest() throws Exception {
    if (loadDirectory() != null) {
      // load until the files run out, unless a maximum is given
      testData.setIterations(testData.getIntParameter("max-batches", Integer.MAX_VALUE));
    }
    super.runTest();
  }

  @Override
  protected boolean needsRecord() {
    return directory == null && loadDirectory() == null;
  }

  @Override
  protected void setUp() throws Exception {
    support = MongoTestSupport.from(testData, TEST_TYPE);
    directory = loadDirectory();
    many = MongoTestSupport.choice(testData, "insert-mode", "many", "one").equals("many");
    ordered = testData.getBooleanParameter("ordered", false);
    String bypass = testData.getParameter("bypass-document-validation");
    bypassValidation = bypass == null ? null : testData.getBooleanParameter("bypass-document-validation", false);
    measureBytes = testData.getBooleanParameter("measure-bytes", false);
    super.setUp();
    if (directory != null) {
      source = MongoDocumentSource.shared(directory, testData.getParameter("file-pattern"),
          testData.getBooleanParameter("recursive", false));
      source.join();
      message("loading " + source.getFileCount() + " files from " + source.getDirectory());
    }
    String settings = support.describe();
    if (!settings.isEmpty()) {
      message("MongoDB settings: " + settings);
    }
  }

  @Override
  protected List<Map<String, Object>> nextBatch(long iteration) throws Exception {
    if (source == null) {
      return super.nextBatch(iteration);
    }
    List<Document> docs = source.next(getBatchSize());
    List<Map<String, Object>> batch = new ArrayList<>(docs.size());
    for (Document d : docs) {
      batch.add(MongoValues.toRecord(d));
    }
    return batch;
  }

  @Override
  protected int insertBatch(List<Map<String, Object>> batch) {
    MongoDbAdapter mongo = support.mongo(adapter());
    MongoCollection<Document> c = support.collection(mongo, target);
    List<Document> docs = new ArrayList<>(batch.size());
    for (Map<String, Object> r : batch) {
      Document d = MongoValues.toDocument(r);
      if (measureBytes) {
        bytes += new RawBsonDocument(d, codec).getByteBuffer().remaining();
      }
      docs.add(d);
    }
    if (many) {
      InsertManyOptions options = new InsertManyOptions().ordered(ordered);
      if (bypassValidation != null) {
        options.bypassDocumentValidation(bypassValidation);
      }
      try {
        c.insertMany(docs, options);
        return docs.size();
      } catch (MongoBulkWriteException e) {
        for (BulkWriteError error : e.getWriteErrors()) {
          countFailure(MongoErrors.byCode(error.getCode()), error.getMessage());
        }
        return e.getWriteResult().getInsertedCount();
      }
    }
    InsertOneOptions options = new InsertOneOptions();
    if (bypassValidation != null) {
      options.bypassDocumentValidation(bypassValidation);
    }
    int inserted = 0;
    for (Document d : docs) {
      try {
        c.insertOne(d, options);
        inserted++;
      } catch (MongoWriteException e) {
        countFailure(MongoErrors.byCode(e.getError().getCode()), e.getError().getMessage());
        if (ordered) {
          break;
        }
      }
    }
    return inserted;
  }

  /** A document the server rejected while the rest of the batch went in. */
  private void countFailure(ErrorCategory category, String detail) {
    DatabaseStats.recordError(category == null ? ErrorCategory.OTHER : category);
    if (failedDocuments++ < 5) {
      message("document rejected: " + detail);
    }
  }

  @Override
  protected void tearDown() {
    try {
      super.tearDown();
      if (measureBytes && bytes > 0) {
        double seconds = elapsedSeconds();
        message(String.format("thread %s wrote %.1f MB (%.2f MB/sec)", threadName, bytes / 1e6,
            seconds > 0 ? bytes / 1e6 / seconds : 0.0));
      }
      if (failedDocuments > 0) {
        message("thread " + threadName + ": " + failedDocuments + " documents were rejected");
      }
      if (source != null) {
        message("files loaded: " + source.getFilesDone() + " of " + source.getFileCount()
            + ", documents read: " + source.getDocuments());
      }
    } finally {
      if (source != null) {
        source.leave();
      }
      support.close();
    }
  }

  /** Bytes of BSON written by this thread (with {@code measure-bytes}). */
  public long getBytesWritten() {
    return bytes;
  }
}
