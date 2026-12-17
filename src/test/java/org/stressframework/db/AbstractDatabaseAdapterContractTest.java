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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The behaviour every {@link DatabaseAdapter} must provide for the generic
 * testers to work. Extend it for each adapter (e.g. a MongoDB adapter test
 * against a test container or local server) and implement the abstract
 * methods.
 */
public abstract class AbstractDatabaseAdapterContractTest {

  /** A new, unopened adapter. */
  protected abstract DatabaseAdapter newAdapter();

  /** Settings for a database the test may freely write to. */
  protected abstract DatabaseConnectionInfo connectionInfo();

  /** A query, in the adapter's language, that matches every record. */
  protected abstract String queryAll();

  /** A query matching records whose {@code field} equals the parameter named {@code param}. */
  protected abstract String queryFieldEquals(String field, String param);

  /** The target used by the tests; its key field is {@code id}. */
  protected Target target() {
    return new Target("contract_test", "id");
  }

  /** Empties the target before each test; the default drops it with the {@code drop} command. */
  protected void prepare(DatabaseAdapter a, Target t) throws Exception {
    a.execute(t, "drop");
  }

  protected DatabaseAdapter adapter;

  @BeforeEach
  void openAdapter() throws Exception {
    adapter = newAdapter();
    adapter.open(connectionInfo());
    prepare(adapter, target());
  }

  @AfterEach
  void closeAdapter() {
    if (adapter != null) {
      adapter.close();
    }
  }

  protected Map<String, Object> record(long id, String name, int qty) {
    Map<String, Object> r = new LinkedHashMap<>();
    r.put("id", id);
    r.put("name", name);
    r.put("qty", qty);
    r.put("price", 9.75);
    r.put("active", Boolean.TRUE);
    r.put("created", Instant.now().truncatedTo(ChronoUnit.MILLIS));
    Map<String, Object> address = new LinkedHashMap<>();
    address.put("city", "Springfield");
    address.put("zip", "12345");
    r.put("address", address);
    return r;
  }

  private static void assertSameValues(Map<String, Object> expected, Map<String, Object> actual) {
    assertNotNull(actual, "record should exist");
    for (String field : new String[] {"id", "name", "qty", "price", "active", "created", "address.city", "address.zip"}) {
      Object e = Records.getPath(expected, field);
      Object a = Records.getPath(actual, field);
      assertTrue(Records.valuesEqual(e, a), field + ": expected <" + e + "> but was <" + a + ">");
    }
  }

  @Test
  void pingsWhenOpen() {
    assertTrue(adapter.ping());
  }

  @Test
  void readsBackWhatWasInserted() throws Exception {
    Map<String, Object> r = record(1, "Ada", 3);
    adapter.insert(target(), r);
    assertSameValues(r, adapter.read(target(), 1L));
  }

  @Test
  void readOfMissingKeyIsNull() throws Exception {
    assertNull(adapter.read(target(), 404L));
  }

  @Test
  void duplicateKeyIsClassified() throws Exception {
    adapter.insert(target(), record(7, "first", 1));
    Exception e = assertThrows(Exception.class, () -> adapter.insert(target(), record(7, "second", 2)));
    assertEquals(ErrorCategory.DUPLICATE_KEY, adapter.classify(e));
  }

  @Test
  void updateChangesOnlyTheGivenFields() throws Exception {
    Map<String, Object> r = record(2, "Grace", 5);
    adapter.insert(target(), r);
    Map<String, Object> changes = new LinkedHashMap<>();
    changes.put("qty", 42);
    changes.put("address.city", "Shelbyville");
    assertTrue(adapter.update(target(), 2L, changes));
    Records.applyChanges(r, changes);
    assertSameValues(r, adapter.read(target(), 2L));
    assertFalse(adapter.update(target(), 999L, changes), "update of a missing record reports false");
  }

  @Test
  void deleteRemovesTheRecord() throws Exception {
    adapter.insert(target(), record(3, "Linus", 1));
    assertTrue(adapter.delete(target(), 3L));
    assertNull(adapter.read(target(), 3L));
    assertFalse(adapter.delete(target(), 3L), "second delete reports false");
  }

  @Test
  void batchInsertsEveryRecord() throws Exception {
    List<Map<String, Object>> batch = new ArrayList<>();
    for (int i = 0; i < 25; i++) {
      batch.add(record(100 + i, "n" + i, i));
    }
    assertEquals(25, adapter.insertBatch(target(), batch));
    assertEquals(25, adapter.query(target(), queryAll(), Collections.<String, Object>emptyMap()));
  }

  @Test
  void queryCountsMatchingRecords() throws Exception {
    for (int i = 0; i < 10; i++) {
      adapter.insert(target(), record(200 + i, "q", i % 3));
    }
    Map<String, Object> params = new LinkedHashMap<>();
    params.put("p", 1);
    assertEquals(3, adapter.query(target(), queryFieldEquals("qty", "p"), params));
  }

  @Test
  void threadSafeAdaptersHandleConcurrentWrites() throws Exception {
    Assumptions.assumeTrue(adapter.isThreadSafe(), "adapter is not thread-safe");
    ExecutorService pool = Executors.newFixedThreadPool(4);
    try {
      List<Future<?>> futures = new ArrayList<>();
      for (int t = 0; t < 4; t++) {
        int base = 1000 + t * 100;
        futures.add(pool.submit(() -> {
          for (int i = 0; i < 50; i++) {
            adapter.insert(target(), record(base + i, "c", i));
          }
          return null;
        }));
      }
      for (Future<?> f : futures) {
        f.get();
      }
    } finally {
      pool.shutdown();
    }
    assertEquals(200, adapter.query(target(), queryAll(), Collections.<String, Object>emptyMap()));
  }
}
