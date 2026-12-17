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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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
 * &lt;/stresstest&gt;
 * </pre>
 */
public class LoadTester extends DatabaseTester {

  public static final String TEST_TYPE = "LoadTester";
  public static final int DEFAULT_BATCH_SIZE = 100;

  private int batchSize;
  private long recordsLoaded;
  private long startNanos;

  @Override
  public String getTestType() {
    return TEST_TYPE;
  }

  @Override
  protected void setUp() {
    requireKeyedRecord();
    batchSize = testData.getElementText("batchsize") != null
        ? testData.getBatchSize()
        : testData.getIntParameter("batch-size", DEFAULT_BATCH_SIZE);
    batchSize = Math.max(1, batchSize);
    startNanos = System.nanoTime();
  }

  @Override
  protected boolean runDatabaseIteration(long iteration) throws Exception {
    List<Map<String, Object>> batch = new ArrayList<>(batchSize);
    for (int i = 0; i < batchSize; i++) {
      batch.add(generator.generate(iteration * batchSize + i));
    }
    return timed("insert-batch", () -> {
      int inserted = adapter().insertBatch(target, batch);
      recordsLoaded += inserted;
      DatabaseStats.addRecordsWritten(inserted);
      sendThreadTelemetry("records", Long.toString(recordsLoaded));
      return inserted == batch.size();
    });
  }

  public long getRecordsLoaded() {
    return recordsLoaded;
  }

  @Override
  protected void tearDown() {
    double seconds = (System.nanoTime() - startNanos) / 1e9;
    String msg = String.format("thread %s loaded %d records in %.1fs (%.0f records/sec)",
        threadName, recordsLoaded, seconds, seconds > 0 ? recordsLoaded / seconds : 0.0);
    message(msg);
    logMessage(msg);
  }
}
