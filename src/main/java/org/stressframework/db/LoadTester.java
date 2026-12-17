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
package org.stressframework.db;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.stressframework.db.querygen.QueryGeneration;
import org.stressframework.db.querygen.QueryGenerationConfig;
import org.stressframework.db.querygen.QuerySampler;

/**
 * Bulk-loads generated records. Each iteration inserts one batch with
 * {@link DatabaseAdapter#insertBatch}; the batch is timed as
 * {@code <operation>.insert-batch}, and the records/second achieved is
 * logged at the end and published as telemetry.
 *
 * <pre>
 * &lt;stresstest&gt;
 *   &lt;testtype&gt;LoadTester&lt;/testtype&gt;
 *   &lt;adapter&gt;mongodb&lt;/adapter&gt;
 *   &lt;target&gt;orders&lt;/target&gt;
 *   &lt;iterations&gt;1000&lt;/iterations&gt;   &lt;!-- batches --&gt;
 *   &lt;batchsize&gt;500&lt;/batchsize&gt;      &lt;!-- records per batch, default 100 --&gt;
 *   &lt;record&gt;...&lt;/record&gt;
 *   &lt;query-generation&gt;              &lt;!-- optional --&gt;
 *     &lt;output&gt;generated-queries.xml&lt;/output&gt;
 *   &lt;/query-generation&gt;
 * &lt;/stresstest&gt;
 * </pre>
 *
 * <p>With {@code <query-generation>} (see {@link QueryGenerationConfig}),
 * the loaders keep a random sample of what they load, shared by all their
 * threads. When the last loader thread finishes, it generates simple and
 * complex queries from the sample, runs each once, keeps those that return
 * data, logs them and writes them to {@code <output>} as a
 * {@code <queries>} file for {@code QueryTester}.
 */
public class LoadTester extends DatabaseTester {

  public static final String TEST_TYPE = "LoadTester";
  public static final int DEFAULT_BATCH_SIZE = 100;

  private int batchSize;
  private long recordsLoaded;
  private long startNanos;
  private QueryGenerationConfig queryConfig;
  private QuerySampler sampler;

  @Override
  public String getTestType() {
    return TEST_TYPE;
  }

  @Override
  protected void setUp() throws Exception {
    if (needsRecord()) {
      requireKeyedRecord();
    }
    batchSize = testData.getElementText("batchsize") != null
        ? testData.getBatchSize()
        : testData.getIntParameter("batch-size", DEFAULT_BATCH_SIZE);
    batchSize = Math.max(1, batchSize);
    queryConfig = QueryGenerationConfig.fromTestData(testData);
    if (queryConfig != null) {
      String key = queryConfig.getOutput() != null ? queryConfig.getOutput() : getOperationName() + "|" + target;
      sampler = QuerySampler.shared(key, queryConfig.getSampleSize());
      sampler.join();
    }
    startNanos = System.nanoTime();
  }

  /** Whether a {@code <record>} is required; testers that load from elsewhere return false. */
  protected boolean needsRecord() {
    return true;
  }

  /** The batch size ({@code <batchsize>} or {@code batch-size}). */
  protected int getBatchSize() {
    return batchSize;
  }

  /** The next batch of records; an empty batch ends the run. The default generates them. */
  protected List<Map<String, Object>> nextBatch(long iteration) throws Exception {
    List<Map<String, Object>> batch = new ArrayList<>(batchSize);
    for (int i = 0; i < batchSize; i++) {
      batch.add(generator.generate(iteration * batchSize + i));
    }
    return batch;
  }

  @Override
  protected boolean runDatabaseIteration(long iteration) throws Exception {
    List<Map<String, Object>> batch = nextBatch(iteration);
    if (batch.isEmpty()) {
      endOfWork();
      return true;
    }
    if (sampler != null) {
      for (Map<String, Object> r : batch) {
        sampler.offer(r);
      }
    }
    return timed("insert-batch", () -> {
      int inserted = insertBatch(batch);
      recordsLoaded += inserted;
      DatabaseStats.addRecordsWritten(inserted);
      sendThreadTelemetry("records", Long.toString(recordsLoaded));
      return inserted == batch.size();
    });
  }

  /** Inserts one batch and returns how many records were inserted; database-specific testers override this. */
  protected int insertBatch(List<Map<String, Object>> batch) throws Exception {
    return adapter().insertBatch(target, batch);
  }

  /** Seconds since the load started. */
  protected double elapsedSeconds() {
    return (System.nanoTime() - startNanos) / 1e9;
  }

  public long getRecordsLoaded() {
    return recordsLoaded;
  }

  @Override
  protected void tearDown() {
    double seconds = elapsedSeconds();
    String msg = String.format("thread %s loaded %d records in %.1fs (%.0f records/sec)",
        threadName, recordsLoaded, seconds, seconds > 0 ? recordsLoaded / seconds : 0.0);
    message(msg);
    logMessage(msg);
    if (sampler != null && sampler.leave()) {
      generateQueries();
    }
  }

  /** Generates, checks, logs and writes queries from the shared sample. */
  private void generateQueries() {
    List<Map<String, Object>> samples = sampler.snapshot();
    if (samples.isEmpty()) {
      message("no records were loaded, so no queries were generated");
      return;
    }
    try {
      connection.beforeIteration();
      try {
        QueryGeneration.forAdapter(queryConfig, adapter(), target).generateLogAndSave(samples, sampler.getSeen(),
            adapter(), target, getOperationName() + " (" + target + ")", this::logBoth);
      } finally {
        connection.afterIteration();
      }
    } catch (IOException | RuntimeException e) {
      message("query generation failed: " + e);
      logMessage("query generation failed: " + e);
    } catch (Exception e) {
      message("query generation failed, cannot connect: " + e);
    }
  }

  private void logBoth(String line) {
    message(line);
    logMessage(line);
  }
}
