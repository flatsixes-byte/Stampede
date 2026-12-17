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
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.mongodb.MongoClientSettings;
import com.mongodb.MongoCredential;
import com.mongodb.MongoSecurityException;
import com.mongodb.MongoSocketOpenException;
import com.mongodb.MongoSocketReadTimeoutException;
import com.mongodb.MongoTimeoutException;
import com.mongodb.MongoWriteException;
import com.mongodb.ServerAddress;
import com.mongodb.WriteConcern;
import com.mongodb.WriteError;
import org.bson.BsonDocument;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.junit.jupiter.api.Test;

import org.stressframework.db.DatabaseAdapterRegistry;
import org.stressframework.db.DatabaseConnectionInfo;
import org.stressframework.db.ErrorCategory;

/** MongoDB adapter behaviour that needs no server. */
class MongoOfflineTest {

  private static Map<String, Object> params(Object... kv) {
    Map<String, Object> m = new LinkedHashMap<>();
    for (int i = 0; i < kv.length; i += 2) {
      m.put((String) kv[i], kv[i + 1]);
    }
    return m;
  }

  @Test
  void adapterIsRegisteredAsMongodb() {
    assertTrue(DatabaseAdapterRegistry.isRegistered("mongodb"));
    assertInstanceOf(MongoDbAdapter.class, DatabaseAdapterRegistry.newAdapter("mongodb"));
  }

  @Test
  void filterPlaceholdersKeepTheirType() {
    MongoQuery q = MongoQuery.parse("{\"status\": \":status\", \"qty\": {\"$gte\": \":min\"}, \"tag\": \"::literal\"}");
    assertEquals(MongoQuery.Kind.FIND, q.getKind());
    Document filter = q.bindFind(params("status", "SHIPPED", "min", 90)).get("filter", Document.class);
    assertEquals("SHIPPED", filter.get("status"));
    assertEquals(90, filter.get("qty", Document.class).get("$gte"));
    assertEquals(":literal", filter.get("tag"));
  }

  @Test
  void placeholderValuesAreConvertedToBson() {
    Instant now = Instant.parse("2026-01-02T03:04:05Z");
    Document filter = MongoQuery.parse("{\"ordered\": {\"$lt\": \":t\"}}").bindFind(params("t", now)).get("filter", Document.class);
    assertEquals(Date.from(now), filter.get("ordered", Document.class).get("$lt"));
  }

  @Test
  void findWithOptionsIsRecognised() {
    Document f = MongoQuery.parse("{\"filter\": {\"status\": \":s\"}, \"sort\": {\"qty\": -1}, \"limit\": 10}")
        .bindFind(params("s", "NEW"));
    assertEquals("NEW", f.get("filter", Document.class).get("status"));
    assertEquals(10, f.get("limit"));
    assertEquals(-1, f.get("sort", Document.class).get("qty"));
  }

  @Test
  void aFieldNamedFilterAloneIsStillAFilterWhenOtherKeysAreNotFindOptions() {
    Document f = MongoQuery.parse("{\"filter\": \"x\", \"status\": \"NEW\"}").bindFind(null);
    assertEquals("x", f.get("filter", Document.class).get("filter"));
  }

  @Test
  void pipelinesAreAggregations() {
    MongoQuery q = MongoQuery.parse("[{\"$match\": {\"address.city\": \":city\"}}, {\"$group\": {\"_id\": \"$status\", \"n\": {\"$sum\": 1}}}]");
    assertEquals(MongoQuery.Kind.AGGREGATE, q.getKind());
    List<Document> stages = q.bindPipeline(params("city", "Boston"));
    assertEquals("Boston", stages.get(0).get("$match", Document.class).get("address.city"));
    assertEquals("$status", stages.get(1).get("$group", Document.class).get("_id"), "$field references are untouched");
  }

  @Test
  void starAndEmptyMatchEverything() {
    assertEquals(new Document(), MongoQuery.parse("*").bindFind(null).get("filter"));
    assertEquals(new Document(), MongoQuery.parse("{}").bindFind(null).get("filter"));
  }

  @Test
  void badQueriesAreReported() {
    assertThrows(IllegalArgumentException.class, () -> MongoQuery.parse("{status: "));
    assertThrows(IllegalArgumentException.class, () -> MongoQuery.parse("[1, 2]"));
    MongoQuery q = MongoQuery.parse("{\"status\": \":missing\"}");
    assertThrows(IllegalArgumentException.class, () -> q.bindFind(Collections.<String, Object>emptyMap()));
  }

  @Test
  void valuesRoundTrip() {
    Map<String, Object> address = params("city", "Boston");
    Map<String, Object> r = params("_id", 5L, "when", Instant.ofEpochMilli(1234), "day", LocalDate.of(2026, 1, 2),
        "address", address, "tags", List.of("a", params("k", 1)));
    Document d = MongoValues.toDocument(r);
    assertInstanceOf(Document.class, d.get("address"));
    assertEquals(new Date(1234), d.get("when"));
    assertInstanceOf(Document.class, ((List<?>) d.get("tags")).get(1));

    d.put("price", new Decimal128(new BigDecimal("9.75")));
    Map<String, Object> back = MongoValues.toRecord(d);
    assertEquals(Instant.ofEpochMilli(1234), back.get("when"));
    assertEquals(new BigDecimal("9.75"), back.get("price"));
    assertEquals(LinkedHashMap.class, back.get("address").getClass());
    assertEquals("Boston", ((Map<?, ?>) back.get("address")).get("city"));
  }

  @Test
  void driverExceptionsAreClassified() {
    ServerAddress addr = new ServerAddress("db1", 27017);
    assertEquals(ErrorCategory.TIMEOUT, MongoErrors.classify(new MongoTimeoutException("no server")));
    assertEquals(ErrorCategory.TIMEOUT, MongoErrors.classify(
        new MongoSocketReadTimeoutException("slow", addr, new java.net.SocketTimeoutException())));
    assertEquals(ErrorCategory.CONNECTION, MongoErrors.classify(new MongoSocketOpenException("refused", addr)));
    assertEquals(ErrorCategory.AUTHENTICATION, MongoErrors.classify(
        new MongoSecurityException(MongoCredential.createCredential("u", "admin", new char[0]), "bad password")));
    assertEquals(ErrorCategory.DUPLICATE_KEY, MongoErrors.classify(
        new MongoWriteException(new WriteError(11000, "E11000 duplicate key", new BsonDocument()), addr, Collections.emptySet())));
    assertEquals(ErrorCategory.CONFLICT, MongoErrors.classify(
        new MongoWriteException(new WriteError(112, "WriteConflict", new BsonDocument()), addr, Collections.emptySet())));
    assertEquals(ErrorCategory.OTHER, MongoErrors.classify(new IllegalStateException("something else")));
  }

  @Test
  void settingsComeFromConnectionInfo() {
    DatabaseConnectionInfo info = DatabaseConnectionInfo.builder()
        .set("hosts", "db1:27018, db2")
        .username("tester").password("secret").database("shop")
        .connectTimeoutMillis(2000).operationTimeoutMillis(5000)
        .option("auth-source", "users").option("write-concern", "majority").option("journal", "true")
        .option("max-pool-size", "50").option("read-preference", "secondaryPreferred").option("app-name", "load")
        .build();
    MongoClientSettings s = MongoDbAdapter.settings(info);
    assertEquals(List.of(new ServerAddress("db1", 27018), new ServerAddress("db2", 27017)), s.getClusterSettings().getHosts());
    assertEquals("users", s.getCredential().getSource());
    assertEquals("tester", s.getCredential().getUserName());
    assertEquals(WriteConcern.MAJORITY.withJournal(true), s.getWriteConcern());
    assertEquals(50, s.getConnectionPoolSettings().getMaxSize());
    assertEquals(2000, s.getSocketSettings().getConnectTimeout(java.util.concurrent.TimeUnit.MILLISECONDS));
    assertEquals(5000, s.getSocketSettings().getReadTimeout(java.util.concurrent.TimeUnit.MILLISECONDS));
    assertEquals("secondaryPreferred", s.getReadPreference().getName());
    assertEquals("load", s.getApplicationName());
    assertEquals("shop", MongoDbAdapter.databaseName(info));
  }

  @Test
  void databaseComesFromUriWhenNotGiven() {
    DatabaseConnectionInfo info = DatabaseConnectionInfo.builder().uri("mongodb://h1,h2/inventory?replicaSet=rs0").build();
    assertEquals("inventory", MongoDbAdapter.databaseName(info));
    assertEquals(2, MongoDbAdapter.settings(info).getClusterSettings().getHosts().size());
    assertEquals("test", MongoDbAdapter.databaseName(DatabaseConnectionInfo.builder().build()));
  }

  @Test
  void localhostIsTheDefaultHost() {
    MongoClientSettings s = MongoDbAdapter.settings(DatabaseConnectionInfo.builder().build());
    assertEquals(List.of(new ServerAddress("localhost", 27017)), s.getClusterSettings().getHosts());
  }
}
