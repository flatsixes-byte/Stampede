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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import org.stressframework.TestFiles;
import org.stressframework.core.StressTester;
import org.stressframework.core.TestData;
import org.stressframework.core.TesterRegistry;
import org.stressframework.db.DatabaseConnectionInfo;
import org.stressframework.db.DatabaseStats;
import org.stressframework.db.Sequences;
import org.stressframework.db.Target;
import org.stressframework.db.querygen.QuerySampler;
import org.stressframework.results.ResponseTimeStats;

/**
 * The MongoDB testers end to end against a real server. Skipped unless
 * {@code STAMPEDE_MONGODB_URI} is set. Uses the database
 * {@code stampede_testers}, which it drops.
 */
@EnabledIfEnvironmentVariable(named = "STAMPEDE_MONGODB_URI", matches = ".+")
class MongoTestersLiveTest {

  private static final String DB = "stampede_testers";

  @TempDir
  Path dir;

  private MongoDbAdapter admin;

  private static final String RECORD =
      "<record>"
          + "<field name='_id' type='long' key='true'>${SEQ}</field>"
          + "<field name='sku'>${AAA-NNNN}</field>"
          + "<field name='status'>${Aa}</field>"
          + "<field name='qty' type='int' update='true'>${NN}</field>"
          + "<field name='address.city' update='true'>${Aaaaa}</field>"
          + "<field name='created' type='timestamp'>${NOW}</field>"
          + "</record>";

  @BeforeEach
  void reset() throws Exception {
    Sequences.reset();
    DatabaseStats.reset();
    QuerySampler.resetAll();
    MongoDocumentSource.resetAll();
    MongoQueryTester.resetExplained();
    ResponseTimeStats.global().reset();
    admin = new MongoDbAdapter();
    admin.open(DatabaseConnectionInfo.builder().uri(System.getenv("STAMPEDE_MONGODB_URI")).database(DB).build());
    admin.execute(null, "drop-database");
  }

  @AfterEach
  void close() {
    admin.close();
  }

  private String testFile(String name, String testType, String params, String body) throws Exception {
    return TestFiles.write(dir, name,
        "<stresstest><testtype>" + testType + "</testtype><toscreen>false</toscreen>"
            + "<connection><uri>" + System.getenv("STAMPEDE_MONGODB_URI") + "</uri><database>" + DB + "</database>"
            + "<options><option name='server-selection-timeout'>5000</option></options></connection>"
            + "<target>orders</target><parameters>" + params + "</parameters>" + body + "</stresstest>");
  }

  private static StressTester run(String file) throws Exception {
    StressTester tester = TesterRegistry.newTester(new TestData(file).getTestType());
    tester.initialize(tester.getTestDataInstance(file), "1");
    tester.runTest();
    return tester;
  }

  /** Total count and failures of every statistic starting with the prefix. */
  private static long[] totals(String prefix) {
    long count = 0;
    long failures = 0;
    for (Map.Entry<String, ResponseTimeStats.Summary> e : ResponseTimeStats.global().summaries().entrySet()) {
      if (e.getKey().startsWith(prefix)) {
        count += e.getValue().count;
        failures += e.getValue().failures;
      }
    }
    return new long[] {count, failures};
  }

  private long count() {
    return admin.collection(new Target("orders", "_id")).countDocuments();
  }

  @Test
  void generatedLoadWritesQueriesThatTheQueryTesterRuns() throws Exception {
    Path queries = dir.resolve("queries.xml");
    MongoLoadTester load = (MongoLoadTester) run(testFile("load.xml", "MongoLoadTester",
        "<param name='measure-bytes'>true</param>",
        "<iterations>10</iterations><batchsize>100</batchsize>" + RECORD
            + "<query-generation><count>15</count><output>" + queries + "</output></query-generation>"));
    assertEquals(1000, load.getRecordsLoaded());
    assertEquals(1000, count());
    assertTrue(load.getBytesWritten() > 0);
    assertTrue(Files.isRegularFile(queries));

    run(testFile("query.xml", "MongoQueryTester", "<param name='explain'>true</param>",
        "<iterations>150</iterations><queries file='" + queries + "'/>"));
    long[] t = totals("MongoQueryTester.gen-");
    assertEquals(150, t[0]);
    assertEquals(0, t[1]);
    assertEquals("errors: none", DatabaseStats.summary());
  }

  @Test
  void directoryLoadThenQueriesGeneratedFromTheDatabase() throws Exception {
    Path data = Files.createDirectories(dir.resolve("data"));
    StringBuilder lines = new StringBuilder();
    for (int i = 0; i < 300; i++) {
      lines.append("{\"_id\": ").append(i).append(", \"status\": \"").append(i % 3 == 0 ? "NEW" : "PAID")
          .append("\", \"qty\": ").append(i % 50).append(", \"shipTo\": {\"city\": \"")
          .append(i % 2 == 0 ? "Boston" : "Austin").append("\"}, \"ordered\": {\"$date\": \"2026-0")
          .append(1 + i % 9).append("-01T00:00:00Z\"}}\n");
    }
    Files.write(data.resolve("orders-1.jsonl"), lines.toString().getBytes(StandardCharsets.UTF_8));
    Files.write(data.resolve("orders-2.json"),
        "[{\"_id\": 1000, \"status\": \"NEW\", \"qty\": 5}]".getBytes(StandardCharsets.UTF_8));

    MongoLoadTester load = (MongoLoadTester) run(testFile("load.xml", "MongoLoadTester",
        "<param name='load-directory'>" + data + "</param>", "<batchsize>64</batchsize>"));
    assertEquals(301, load.getRecordsLoaded());
    assertEquals(301, count());

    run(testFile("query.xml", "MongoQueryTester", "",
        "<iterations>100</iterations><query-generation><count>12</count><kinds>all</kinds></query-generation>"));
    long[] t = totals("MongoQueryTester.gen-");
    assertEquals(100, t[0]);
    assertEquals(0, t[1]);
  }

  @Test
  void rerunningADirectoryLoadCountsDuplicatesAndKeepsGoing() throws Exception {
    Path data = Files.createDirectories(dir.resolve("dups"));
    Files.write(data.resolve("a.jsonl"), "{\"_id\": 1}\n{\"_id\": 2}\n{\"_id\": 3}\n".getBytes(StandardCharsets.UTF_8));
    admin.insert(new Target("orders", "_id"), new Document("_id", 2));
    MongoLoadTester load = (MongoLoadTester) run(testFile("load.xml", "MongoLoadTester",
        "<param name='load-directory'>" + data + "</param>", "<batchsize>10</batchsize>"));
    assertEquals(2, load.getRecordsLoaded(), "unordered insert keeps going past the duplicate");
    assertEquals(3, count());
    assertTrue(DatabaseStats.summary().contains("DUPLICATE_KEY"), DatabaseStats.summary());
  }

  @Test
  void crudLifecycleInEveryStyleWithGeneratedQueries() throws Exception {
    String[][] styles = {
        {"insert", "set", "delete"}, {"upsert", "inc", "find-and-delete"},
        {"insert", "replace", "delete"}, {"insert", "find-and-modify", "delete"}};
    for (String[] s : styles) {
      ResponseTimeStats.global().reset();
      run(testFile("crud.xml", "MongoCRUDTester",
          "<param name='create-style'>" + s[0] + "</param><param name='update-style'>" + s[1] + "</param>"
              + "<param name='delete-style'>" + s[2] + "</param><param name='causal-consistency'>true</param>",
          "<iterations>40</iterations>" + RECORD + "<query-generation/>"));
      String styleName = String.join("/", s);
      assertEquals(0, totals("MongoCRUDTester")[1], styleName + " failures");
      assertEquals(40, totals("MongoCRUDTester.query-")[0], styleName);
      assertEquals(0, count(), styleName + " leaves nothing behind");
    }
    assertEquals("errors: none", DatabaseStats.summary());
  }

  @Test
  void crudMixWithQueriesCleansUp() throws Exception {
    run(testFile("mix.xml", "MongoCRUDTester",
        "<param name='mode'>mix</param><param name='initial-records'>50</param><param name='delete-weight'>5</param>"
            + "<param name='write-concern'>majority</param>",
        "<iterations>400</iterations>" + RECORD + "<query-generation><weight>25</weight></query-generation>"));
    assertEquals(0, totals("MongoCRUDTester")[1]);
    assertTrue(totals("MongoCRUDTester.query-")[0] > 30);
    assertEquals(0, count());
  }

  @Test
  void queryTypesAndRequiredIndexes() throws Exception {
    run(testFile("load.xml", "MongoLoadTester", "", "<iterations>4</iterations><batchsize>50</batchsize>" + RECORD));
    String queries = "<queries>"
        + "<query name='count-all' type='count' min-results='200' max-results='200'><text>{}</text></query>"
        + "<query name='skus' type='distinct' field='sku' min-results='1'><text>{}</text></query>"
        + "<query name='by-qty' max-time-ms='2000' batch-size='10' comment='stampede'><text>{\"qty\": {\"$gte\": 0}}</text></query>"
        + "</queries>";
    run(testFile("q.xml", "MongoQueryTester", "<param name='explain'>true</param>", "<iterations>30</iterations>" + queries));
    assertEquals(0, totals("MongoQueryTester")[1]);

    String needsIndex = "<queries><query name='scan' require-index='true'><text>{\"sku\": \"x\"}</text></query></queries>";
    StressTester t = TesterRegistry.newTester("MongoQueryTester");
    String file = testFile("scan.xml", "MongoQueryTester", "", "<iterations>1</iterations>" + needsIndex);
    t.initialize(t.getTestDataInstance(file), "1");
    Exception e = assertThrows(IllegalStateException.class, t::runTest);
    assertTrue(e.getMessage().contains("collection scan"), e.getMessage());

    admin.execute(new Target("orders", "_id"), "index {\"sku\": 1}");
    MongoQueryTester.resetExplained();
    run(file);
    assertNotNull(ResponseTimeStats.global().summary("MongoQueryTester.scan"));
  }

  @Test
  void transactionsNeedAReplicaSet() throws Exception {
    Document hello = admin.database().runCommand(new Document("hello", 1));
    String file = testFile("tx.xml", "MongoCRUDTester", "<param name='transactions'>true</param>",
        "<iterations>20</iterations>" + RECORD);
    if (!hello.containsKey("setName") && !"isdbgrid".equals(hello.getString("msg"))) {
      StressTester t = TesterRegistry.newTester("MongoCRUDTester");
      t.initialize(t.getTestDataInstance(file), "1");
      Exception e = assertThrows(IllegalArgumentException.class, t::runTest);
      assertTrue(e.getMessage().contains("replica set"), e.getMessage());
      return;
    }
    run(file);
    assertEquals(0, totals("MongoCRUDTester")[1]);
    assertEquals(0, count());
  }
}
