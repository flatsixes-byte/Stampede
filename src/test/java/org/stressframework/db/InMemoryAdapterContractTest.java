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
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import org.stressframework.db.memory.InMemoryAdapter;

class InMemoryAdapterContractTest extends AbstractDatabaseAdapterContractTest {

  @Override
  protected DatabaseAdapter newAdapter() {
    return new InMemoryAdapter();
  }

  @Override
  protected DatabaseConnectionInfo connectionInfo() {
    return DatabaseConnectionInfo.builder().database("contract").build();
  }

  @Override
  protected String queryAll() {
    return "*";
  }

  @Override
  protected String queryFieldEquals(String field, String param) {
    return field + " = :" + param;
  }

  @Test
  void queryLanguageSupportsComparisonsNestedFieldsAndLiterals() throws Exception {
    for (int i = 0; i < 10; i++) {
      adapter.insert(target(), record(i, i % 2 == 0 ? "even" : "odd", i));
    }
    Map<String, Object> p = new LinkedHashMap<>();
    p.put("min", 7);
    assertEquals(3, adapter.query(target(), "qty >= :min", p));
    assertEquals(2, adapter.query(target(), "qty < 4 and name = 'even'", Collections.<String, Object>emptyMap()));
    assertEquals(10, adapter.query(target(), "address.city = \"Springfield\" and active = true", null));
    assertThrows(IllegalArgumentException.class, () -> adapter.query(target(), "qty ~ 3", null));
  }

  @Test
  void separateInstancesShareTheSameDatabase() throws Exception {
    adapter.insert(target(), record(1, "shared", 1));
    InMemoryAdapter other = new InMemoryAdapter();
    other.open(connectionInfo());
    try {
      assertEquals("shared", other.read(target(), 1L).get("name"));
    } finally {
      other.close();
    }
  }

  @Test
  void simulatedFailuresAreTimeouts() {
    InMemoryAdapter flaky = new InMemoryAdapter();
    flaky.open(DatabaseConnectionInfo.builder().database("flaky").option("failure-rate", "1.0").build());
    Exception e = assertThrows(DatabaseException.class, () -> flaky.read(target(), 1L));
    assertEquals(ErrorCategory.TIMEOUT, flaky.classify(e));
  }
}
