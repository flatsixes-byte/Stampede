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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import org.stressframework.db.AbstractDatabaseAdapterContractTest;
import org.stressframework.db.DatabaseAdapter;
import org.stressframework.db.DatabaseConnectionInfo;
import org.stressframework.db.ErrorCategory;
import org.stressframework.db.Target;

/**
 * Runs the adapter contract against a real MongoDB. Skipped unless
 * {@code STAMPEDE_MONGODB_URI} is set, e.g.
 * {@code STAMPEDE_MONGODB_URI=mongodb://localhost:27017 mvn test}.
 * Uses (and drops collections in) the database {@code stampede_contract}.
 */
@EnabledIfEnvironmentVariable(named = "STAMPEDE_MONGODB_URI", matches = ".+")
class MongoDbAdapterContractTest extends AbstractDatabaseAdapterContractTest {

  @Override
  protected DatabaseAdapter newAdapter() {
    return new MongoDbAdapter();
  }

  @Override
  protected DatabaseConnectionInfo connectionInfo() {
    return DatabaseConnectionInfo.builder()
        .uri(System.getenv("STAMPEDE_MONGODB_URI"))
        .database("stampede_contract")
        .option("server-selection-timeout", "5000")
        .build();
  }

  @Override
  protected String queryAll() {
    return "{}";
  }

  @Override
  protected String queryFieldEquals(String field, String param) {
    return "{\"" + field + "\": \":" + param + "\"}";
  }

  private void insertTen() throws Exception {
    for (int i = 0; i < 10; i++) {
      adapter.insert(target(), record(i, i % 2 == 0 ? "even" : "odd", i));
    }
  }

  @Test
  void findOptionsAndAggregationsCountResults() throws Exception {
    insertTen();
    Map<String, Object> p = new LinkedHashMap<>();
    p.put("min", 7);
    assertEquals(3, adapter.query(target(), "{\"qty\": {\"$gte\": \":min\"}}", p));
    assertEquals(2, adapter.query(target(), "{\"filter\": {}, \"sort\": {\"qty\": -1}, \"limit\": 2}", null));
    assertEquals(10, adapter.query(target(), "{\"address.city\": \"Springfield\", \"active\": true}", null));
    assertEquals(2, adapter.query(target(),
        "[{\"$group\": {\"_id\": \"$name\", \"n\": {\"$sum\": 1}}}]", Collections.<String, Object>emptyMap()));
  }

  @Test
  void serverMetricsComeFromServerStatus() throws Exception {
    org.stressframework.results.ServerSample sample;
    try {
      sample = adapter.serverMetrics();
    } catch (org.stressframework.db.DatabaseException e) {
      // a user without the serverStatus action, e.g. on Atlas's free tier: refused in so many words
      assertTrue(e.getMessage().startsWith("serverStatus: ") && !e.getMessage().contains("full response"), e.getMessage());
      return;
    }
    assertTrue(sample.getGauges().get("connections.current") >= 1, sample.getGauges().toString());
    assertTrue(sample.getCounters().get("operations.commands") > 0, sample.getCounters().toString());
    assertTrue(sample.getGauges().containsKey("cache MB.used"), "WiredTiger: " + sample.getGauges());
  }

  @Test
  void setupCommandsWork() throws Exception {
    assertTrue(adapter.execute(target(), "create").contains("contract_test"));
    insertTen();
    assertEquals("contract_test has 10 documents", adapter.execute(target(), "count"));
    assertTrue(adapter.execute(target(), "index {\"name\": 1, \"qty\": -1}").startsWith("created index"));
    assertTrue(adapter.execute(null, "command {\"ping\": 1}").contains("ok"));
    assertTrue(adapter.execute(target(), "clear").startsWith("cleared 10"));
    assertThrows(IllegalArgumentException.class, () -> adapter.execute(target(), "explode"));
  }

  @Test
  void keyIndexIsCreatedForNonIdKeys() throws Exception {
    Target byEmail = new Target("contract_email", "email");
    adapter.execute(byEmail, "drop");
    Map<String, Object> r = new LinkedHashMap<>();
    r.put("email", "a@example.com");
    adapter.insert(byEmail, r);
    Exception e = assertThrows(Exception.class, () -> adapter.insert(byEmail, new LinkedHashMap<>(r)));
    assertEquals(ErrorCategory.DUPLICATE_KEY, adapter.classify(e));
    adapter.execute(byEmail, "drop");
  }

  @Test
  void unreachableServerFailsWhenOpening() {
    MongoDbAdapter dead = new MongoDbAdapter();
    Exception e = assertThrows(Exception.class, () -> dead.open(DatabaseConnectionInfo.builder()
        .uri("mongodb://127.0.0.1:1").option("server-selection-timeout", "500").build()));
    ErrorCategory c = dead.classify(e);
    assertTrue(c == ErrorCategory.TIMEOUT || c == ErrorCategory.CONNECTION, "was " + c);
  }

  @Test
  void sampleReturnsRandomRecords() throws Exception {
    insertTen();
    assertEquals(4, adapter.sample(target(), 4).size());
    assertEquals(10, adapter.sample(target(), 50).size());
  }
}
