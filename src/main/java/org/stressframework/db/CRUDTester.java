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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import org.stressframework.db.querygen.GeneratedQuery;
import org.stressframework.db.querygen.QueryGeneration;
import org.stressframework.db.querygen.QueryGenerationConfig;
import org.stressframework.db.querygen.QuerySampler;
import org.stressframework.db.querygen.RenderedQuery;

/**
 * Create / read / update / delete testing, in one of two modes
 * ({@code mode} parameter).
 *
 * <p><b>lifecycle</b> (default): every iteration creates a record, reads it
 * back and verifies it, updates it, reads and verifies again, deletes it
 * and confirms it is gone. Each step is timed separately
 * ({@code <operation>.create}, {@code .read}, {@code .update},
 * {@code .read-updated}, {@code .delete}, {@code .verify-deleted}). This
 * finds correctness problems under load, not just slowness.
 *
 * <p><b>mix</b>: a weighted workload over the records this thread has
 * created - more realistic for performance figures. Parameters
 * {@code read-weight} (70), {@code update-weight} (20),
 * {@code insert-weight} (10), {@code delete-weight} (0),
 * {@code initial-records} (100, inserted before timing starts),
 * {@code max-records} (10000, per thread) and {@code cleanup} (true:
 * delete this thread's records at the end).
 *
 * <p>{@code verify} (default true) compares what is read with what was
 * written; set it to false to measure raw speed only.
 *
 * <p><b>Generated queries</b> (optional, {@code <query-generation>}, see
 * {@link QueryGenerationConfig}): a query is built from a record this
 * thread knows is in the database, using that record's values, and must
 * find at least that record (exactly one for a {@code key} query). This
 * checks that indexes and queries see writes under load. In lifecycle mode
 * it is an extra step after the updated record is read back; in mix mode it
 * is an operation with weight {@code <weight>} (default 10). Statistics
 * are per kind: {@code <operation>.query-eq}, {@code .query-range}, ...
 */
public class CRUDTester extends DatabaseTester {

  public static final String TEST_TYPE = "CRUDTester";

  enum Mode { LIFECYCLE, MIX }

  enum Op { READ, UPDATE, INSERT, DELETE, QUERY }

  private Mode mode;
  private boolean verify;

  // mix mode state: this thread's records and what they should contain
  private final List<Object> keys = new ArrayList<>();
  private final Map<Object, Integer> keyIndex = new HashMap<>();
  private final Map<Object, Map<String, Object>> expected = new HashMap<>();
  private int[] weights;
  private int totalWeight;
  private int maxRecords;
  private boolean cleanup;

  // generated queries (optional)
  private QueryGenerationConfig queryConfig;
  private QueryGeneration queryGeneration;
  private final QuerySampler recent = new QuerySampler(50);

  @Override
  public String getTestType() {
    return TEST_TYPE;
  }

  @Override
  protected void setUp() throws Exception {
    requireKeyedRecord();
    verify = testData.getBooleanParameter("verify", true);
    queryConfig = QueryGenerationConfig.fromTestData(testData);
    String m = testData.getParameter("mode", "lifecycle").trim().toLowerCase(Locale.ROOT);
    if (m.equals("lifecycle")) {
      mode = Mode.LIFECYCLE;
      return;
    }
    if (!m.equals("mix")) {
      throw new IllegalArgumentException("CRUDTester mode must be lifecycle or mix, not " + m);
    }
    mode = Mode.MIX;
    weights = new int[] {
        testData.getIntParameter("read-weight", 70),
        testData.getIntParameter("update-weight", 20),
        testData.getIntParameter("insert-weight", 10),
        testData.getIntParameter("delete-weight", 0),
        queryConfig == null ? 0 : queryConfig.getWeight()};
    for (int w : weights) {
      if (w < 0) {
        throw new IllegalArgumentException("weights must not be negative");
      }
      totalWeight += w;
    }
    if (totalWeight == 0) {
      throw new IllegalArgumentException("at least one weight must be positive");
    }
    maxRecords = Math.max(1, testData.getIntParameter("max-records", 10_000));
    cleanup = testData.getBooleanParameter("cleanup", true);

    int initial = Math.min(maxRecords, testData.getIntParameter("initial-records", 100));
    connection.beforeIteration();
    try {
      for (int i = 0; i < initial && alive; i++) {
        Map<String, Object> record = generator.generate(i);
        insertRecord(record);
        track(keyOf(record), record);
      }
    } finally {
      connection.afterIteration();
    }
  }

  @Override
  protected boolean runDatabaseIteration(long iteration) throws Exception {
    return mode == Mode.LIFECYCLE ? lifecycle(iteration) : mix(iteration);
  }

  // ------------------------------------------------------------- lifecycle

  private boolean lifecycle(long iteration) throws Exception {
    Map<String, Object> record = generator.generate(iteration);
    Object key = keyOf(record);

    if (!timed("create", () -> {
      insertRecord(record);
      return true;
    })) {
      return false;
    }
    if (!timed("read", () -> check(record, readRecord(key), "read after create of " + key))) {
      return false;
    }

    Map<String, Object> changes = generator.generateChanges(iteration);
    Map<String, Object> updated = Records.deepCopy(record);
    Records.applyChanges(updated, changes);
    if (!timed("update", () -> found(updateRecord(key, changes, record), "update", key))) {
      return false;
    }
    if (!timed("read-updated", () -> check(updated, readRecord(key), "read after update of " + key))) {
      return false;
    }
    if (queryConfig != null && !generatedQuery(updated)) {
      return false;
    }

    if (!timed("delete", () -> found(deleteRecord(key), "delete", key))) {
      return false;
    }
    if (verify) {
      return timed("verify-deleted", () -> {
        boolean gone = readRecord(key) == null;
        if (!gone) {
          verificationFailed("record " + key + " still present after delete");
        }
        return gone;
      });
    }
    return true;
  }

  // ------------------------------------------------- operations (overridable)

  /** Inserts a new record; database-specific testers override this and the other operations. */
  protected void insertRecord(Map<String, Object> record) throws Exception {
    adapter().insert(target, record);
  }

  /** Reads the record with this key, or null. */
  protected Map<String, Object> readRecord(Object key) throws Exception {
    return adapter().read(target, key);
  }

  /**
   * Applies {@code changes} to the record with this key.
   *
   * @param before what the record holds now (do not modify it)
   * @return false if there was no such record
   */
  protected boolean updateRecord(Object key, Map<String, Object> changes, Map<String, Object> before)
      throws Exception {
    return adapter().update(target, key, changes);
  }

  /** Deletes the record with this key; false if there was none. */
  protected boolean deleteRecord(Object key) throws Exception {
    return adapter().delete(target, key);
  }

  /**
   * Runs a query generated from {@code record}, which must be in the
   * database, and checks that it finds it.
   */
  private boolean generatedQuery(Map<String, Object> record) throws Exception {
    if (queryGeneration == null) {
      queryGeneration = QueryGeneration.forAdapter(queryConfig, adapter(), target);
    }
    GeneratedQuery q = queryGeneration.getGenerator().generateFor(record, recent.snapshot());
    recent.offer(record);
    if (q == null) {
      return true;
    }
    RenderedQuery r = queryGeneration.render("query-" + q.getKind().label(), q);
    return timed(r.getName(), () -> {
      long n = runGeneratedQuery(r);
      boolean ok = q.getKind() == org.stressframework.db.querygen.QueryGenerator.Kind.KEY ? n == 1 : n >= 1;
      if (!ok) {
        verificationFailed("generated query returned " + n + " results but should find record "
            + Records.getPath(record, target.getKeyField()) + ": " + q.describe() + " -> " + r.getText()
            + " " + r.getParams());
      }
      return ok;
    });
  }

  /** Runs a generated query and returns the number of results; database-specific testers may override. */
  protected long runGeneratedQuery(RenderedQuery query) throws Exception {
    return adapter().query(target, query.getText(), query.getParams());
  }

  /** Whether reads are compared with what was written ({@code verify} parameter). */
  protected boolean isVerifying() {
    return verify;
  }

  // ------------------------------------------------------------------- mix

  private boolean mix(long iteration) throws Exception {
    Op op = keys.isEmpty() ? Op.INSERT : pick();
    if (op == Op.INSERT && keys.size() >= maxRecords) {
      op = Op.READ;
    }
    switch (op) {
      case INSERT: {
        Map<String, Object> record = generator.generate(iteration);
        boolean ok = timed("insert", () -> {
          insertRecord(record);
          return true;
        });
        track(keyOf(record), record);
        return ok;
      }
      case READ: {
        Object key = randomKey();
        return timed("read", () -> check(expected.get(key), readRecord(key), "read of " + key));
      }
      case QUERY:
        return generatedQuery(expected.get(randomKey()));
      case UPDATE: {
        Object key = randomKey();
        Map<String, Object> changes = generator.generateChanges(iteration);
        Map<String, Object> before = expected.get(key);
        boolean ok = timed("update", () -> found(updateRecord(key, changes, before), "update", key));
        if (ok) {
          Records.applyChanges(expected.get(key), changes);
        }
        return ok;
      }
      default: {
        Object key = randomKey();
        boolean ok = timed("delete", () -> found(deleteRecord(key), "delete", key));
        untrack(key);
        return ok;
      }
    }
  }

  private Op pick() {
    int r = ThreadLocalRandom.current().nextInt(totalWeight);
    for (int i = 0; i < weights.length; i++) {
      r -= weights[i];
      if (r < 0) {
        return Op.values()[i];
      }
    }
    return Op.READ;
  }

  private Object randomKey() {
    return keys.get(ThreadLocalRandom.current().nextInt(keys.size()));
  }

  private void track(Object key, Map<String, Object> record) {
    keyIndex.put(key, keys.size());
    keys.add(key);
    expected.put(key, Records.deepCopy(record));
  }

  /** O(1) removal: move the last key into the removed key's slot. */
  private void untrack(Object key) {
    Integer index = keyIndex.remove(key);
    expected.remove(key);
    if (index == null) {
      return;
    }
    Object last = keys.remove(keys.size() - 1);
    if (index < keys.size()) {
      keys.set(index, last);
      keyIndex.put(last, index);
    }
  }

  @Override
  protected void tearDown() {
    if (mode != Mode.MIX || !cleanup || keys.isEmpty() || connection == null) {
      return;
    }
    int removed = 0;
    try {
      connection.beforeIteration();
      for (Object key : new ArrayList<>(keys)) {
        try {
          if (adapter().delete(target, key)) {
            removed++;
          }
        } catch (Exception e) {
          message("cleanup of " + key + " failed: " + e);
        }
      }
    } catch (Exception e) {
      message("cleanup skipped, cannot connect: " + e);
    } finally {
      connection.afterIteration();
    }
    message("thread " + threadName + " removed " + removed + " records during cleanup");
    keys.clear();
    keyIndex.clear();
    expected.clear();
  }

  /** Number of records this thread is tracking (mix mode). */
  public int getTrackedRecordCount() {
    return keys.size();
  }

  // ---------------------------------------------------------------- checks

  private Object keyOf(Map<String, Object> record) {
    Object key = Records.getPath(record, target.getKeyField());
    if (key == null) {
      throw new IllegalStateException("generated record has no value for key field " + target.getKeyField());
    }
    return key;
  }

  private boolean check(Map<String, Object> want, Map<String, Object> actual, String what) {
    if (!verify) {
      return actual != null;
    }
    List<String> diffs = recordSpec.verify(want, actual);
    if (!diffs.isEmpty()) {
      verificationFailed(what + ": " + diffs);
      return false;
    }
    return true;
  }

  private boolean found(boolean found, String what, Object key) {
    if (!found) {
      verificationFailed(what + " found no record with key " + key);
    }
    return found;
  }
}
