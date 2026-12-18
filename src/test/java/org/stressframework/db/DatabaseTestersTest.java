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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.stressframework.TestFiles;
import org.stressframework.config.StressConfig;
import org.stressframework.core.StressManager;
import org.stressframework.core.StressTester;
import org.stressframework.core.TesterRegistry;
import org.stressframework.db.memory.InMemoryAdapter;
import org.stressframework.results.ResponseTimeStats;

/** Runs the generic database testers end to end against the in-memory adapter. */
class DatabaseTestersTest {

  @TempDir
  Path dir;

  private static final String RECORD =
      "<record>"
          + "<field name='id' type='long' key='true'>${SEQ}</field>"
          + "<field name='sku'>${AAA-NNNN}</field>"
          + "<field name='qty' type='int' update='true'>${NN}</field>"
          + "<field name='address.city' update='true'>${Aaaaaa}</field>"
          + "<field name='created' type='timestamp'>${NOW}</field>"
          + "</record>";

  @BeforeEach
  void reset() {
    Sequences.reset();
    InMemoryAdapter.dropAll();
    DatabaseStats.reset();
    ResponseTimeStats.global().reset();
  }

  private String testFile(String name, String testType, String body) throws Exception {
    return TestFiles.write(dir, name,
        "<stresstest>"
            + "<testtype>" + testType + "</testtype>"
            + "<toscreen>false</toscreen>"
            + "<adapter>memory</adapter>"
            + "<connection><database>testdb</database></connection>"
            + "<target>orders</target>"
            + body
            + "</stresstest>");
  }

  private static StressTester run(String file) throws Exception {
    StressTester tester = TesterRegistry.newTester(new org.stressframework.core.TestData(file).getTestType());
    tester.initialize(tester.getTestDataInstance(file), "1");
    tester.runTest();
    return tester;
  }

  @Test
  void connectionModeComesFromTheConnectionSettingsUnlessTheTestSetsIt() throws Exception {
    String fromConnection = TestFiles.write(dir, "mode-conn.xml",
        "<stresstest><testtype>CRUDTester</testtype><toscreen>false</toscreen><adapter>memory</adapter>"
            + "<connection><database>testdb</database>"
            + "<options><option name='connection-mode'>shared</option></options></connection>"
            + "<target>orders</target><iterations>1</iterations>"
            + "<parameters><param name='mode'>lifecycle</param></parameters>" + RECORD + "</stresstest>");
    assertEquals(ConnectionMode.SHARED, ((DatabaseTester) run(fromConnection)).connection.getMode(),
        "set once with the connection, not in every test file");

    String testWins = TestFiles.write(dir, "mode-test.xml",
        "<stresstest><testtype>CRUDTester</testtype><toscreen>false</toscreen><adapter>memory</adapter>"
            + "<connection><database>testdb</database>"
            + "<options><option name='connection-mode'>shared</option></options></connection>"
            + "<target>orders</target><iterations>1</iterations>"
            + "<parameters><param name='mode'>lifecycle</param><param name='connection-mode'>per-iteration</param>"
            + "</parameters>" + RECORD + "</stresstest>");
    assertEquals(ConnectionMode.PER_ITERATION, ((DatabaseTester) run(testWins)).connection.getMode(),
        "a test's own setting wins");
  }

  private static ResponseTimeStats.Summary stats(String op) {
    ResponseTimeStats.Summary s = ResponseTimeStats.global().summary(op);
    assertNotNull(s, "no stats recorded for " + op + "; have " + ResponseTimeStats.global().summaries().keySet());
    return s;
  }

  @Test
  void loadTesterInsertsBatches() throws Exception {
    LoadTester t = (LoadTester) run(testFile("load.xml", "LoadTester",
        "<iterations>8</iterations><batchsize>25</batchsize>" + RECORD));
    assertEquals(200, t.getRecordsLoaded());
    assertEquals(200, InMemoryAdapter.size("testdb", "orders"));
    assertEquals(8, stats("LoadTester.insert-batch").count);
    assertEquals(0, stats("LoadTester.insert-batch").failures);
    assertEquals(200, DatabaseStats.getRecordsWritten());
    assertEquals(1, stats("LoadTester.connect").count);
  }

  @Test
  void crudLifecycleVerifiesEveryStepAndLeavesNothingBehind() throws Exception {
    run(testFile("crud.xml", "CRUDTester", "<iterations>30</iterations>" + RECORD));
    for (String step : new String[] {"create", "read", "update", "read-updated", "delete", "verify-deleted"}) {
      ResponseTimeStats.Summary s = stats("CRUDTester." + step);
      assertEquals(30, s.count, step);
      assertEquals(0, s.failures, step);
    }
    assertEquals(0, stats("CRUDTester").failures);
    assertEquals(0, InMemoryAdapter.size("testdb", "orders"));
    assertEquals("errors: none", DatabaseStats.summary());
  }

  @Test
  void crudMixRunsWeightedOperationsAndCleansUp() throws Exception {
    CRUDTester t = (CRUDTester) run(testFile("mix.xml", "CRUDTester",
        "<iterations>400</iterations>"
            + "<parameters><param name='mode'>mix</param><param name='initial-records'>20</param>"
            + "<param name='read-weight'>50</param><param name='update-weight'>25</param>"
            + "<param name='insert-weight'>15</param><param name='delete-weight'>10</param></parameters>"
            + RECORD));
    long ops = 0;
    for (String op : new String[] {"read", "update", "insert", "delete"}) {
      ResponseTimeStats.Summary s = stats("CRUDTester." + op);
      assertEquals(0, s.failures, op);
      ops += s.count;
    }
    assertEquals(400, ops);
    assertTrue(stats("CRUDTester.read").count > stats("CRUDTester.delete").count);
    assertEquals(0, t.getTrackedRecordCount());
    assertEquals(0, InMemoryAdapter.size("testdb", "orders"), "cleanup removes this thread's records");
  }

  @Test
  void queryTesterChecksResultCountsPerQuery() throws Exception {
    run(testFile("load.xml", "LoadTester", "<iterations>1</iterations><batchsize>50</batchsize>" + RECORD));
    run(testFile("query.xml", "QueryTester",
        "<iterations>60</iterations><queries>"
            + "<query name='all' weight='1' min-results='50' max-results='50'><text>*</text></query>"
            + "<query name='at-least' weight='1' min-results='0'>"
            + "  <text>qty &gt;= :min</text><param name='min' type='int'>${N}</param></query>"
            + "<query name='impossible' weight='1' min-results='1'><text>qty &lt; 0</text></query>"
            + "</queries>"));
    assertEquals(0, stats("QueryTester.all").failures);
    assertEquals(0, stats("QueryTester.at-least").failures);
    ResponseTimeStats.Summary impossible = stats("QueryTester.impossible");
    assertEquals(impossible.count, impossible.failures, "every run of the impossible query fails its range check");
    assertEquals(impossible.count, DatabaseStats.getErrorCount(ErrorCategory.VERIFICATION));
  }

  @Test
  void setupTesterRunsCommandsOnce() throws Exception {
    run(testFile("load.xml", "LoadTester", "<iterations>1</iterations><batchsize>10</batchsize>" + RECORD));
    assertEquals(10, InMemoryAdapter.size("testdb", "orders"));
    run(testFile("setup.xml", "SetupTester", "<commands><command>count</command><command>clear</command></commands>"));
    assertEquals(0, InMemoryAdapter.size("testdb", "orders"));
    assertEquals(2, stats("SetupTester.command").count);

    String bad = testFile("bad.xml", "SetupTester", "<commands><command>explode</command></commands>");
    IllegalStateException e = assertThrows(IllegalStateException.class, () -> run(bad));
    assertTrue(e.getMessage().contains("explode"), e.getMessage());
    assertEquals(1, stats("SetupTester").failures, "an unknown command fails the setup");
  }

  @Test
  void failuresAreCountedByCategoryAndConnectionsCanBePerIteration() throws Exception {
    run(TestFiles.write(dir, "flaky.xml",
        "<stresstest><testtype>CRUDTester</testtype><toscreen>false</toscreen><adapter>memory</adapter>"
            + "<connection><database>flaky</database><options><option name='failure-rate'>0.3</option></options></connection>"
            + "<target>orders</target><iterations>40</iterations>"
            + "<parameters><param name='connection-mode'>per-iteration</param></parameters>"
            + RECORD + "</stresstest>"));
    assertEquals(40, stats("CRUDTester.connect").count, "one connection per iteration");
    long timeouts = DatabaseStats.getErrorCount(ErrorCategory.TIMEOUT);
    assertTrue(timeouts > 0, "simulated timeouts should be classified");
    assertEquals(timeouts, stats("CRUDTester").failures);
  }

  @Test
  void missingConfigurationIsAClearError() throws Exception {
    LoadTester t = new LoadTester();
    t.initialize(t.getTestDataInstance(testFile("norec.xml", "LoadTester", "")), "1");
    IllegalArgumentException e = assertThrows(IllegalArgumentException.class, t::runTest);
    assertTrue(e.getMessage().contains("<record>"), e.getMessage());
  }

  @Test
  void failedSetupStopsTheStressRun() throws Exception {
    StressConfig config = new StressConfig();
    config.setResultsDir(dir.resolve("results").toString());
    config.setMaxUsers(2);
    config.setTotalUsers(2);
    config.setPollIntervalMillis(50);
    config.setTelemetryPort(StressConfig.DISABLED);
    config.setCmdPort(StressConfig.DISABLED);
    config.setWatcherPort(StressConfig.DISABLED);
    config.getSetupLocations().add(testFile("bad.xml", "SetupTester", "<commands><command>explode</command></commands>"));
    config.getTestLocations().add(testFile("crud.xml", "CRUDTester", "<iterations>5</iterations>" + RECORD));
    StressManager manager = new StressManager(config);
    manager.initialize();
    assertEquals(1, manager.runTests(), "a failed setup fails the run");
    assertNull(ResponseTimeStats.global().summary("CRUDTester.create"), "no load ran");
  }

  @Test
  void stressManagerRunsSetupThenConcurrentUsers() throws Exception {
    String setup = testFile("setup.xml", "SetupTester", "<commands><command>create</command></commands>");
    String crud = testFile("crud.xml", "CRUDTester", "<iterations>25</iterations>" + RECORD);
    StressConfig config = new StressConfig();
    config.setResultsDir(dir.resolve("results").toString());
    config.setMinUsers(0);
    config.setMaxUsers(4);
    config.setTotalUsers(4);
    config.setPollIntervalMillis(50);
    config.setTelemetryPort(StressConfig.DISABLED);
    config.setCmdPort(StressConfig.DISABLED);
    config.setWatcherPort(StressConfig.DISABLED);
    config.getSetupLocations().add(setup);
    config.getTestLocations().add(crud);

    StressManager manager = new StressManager(config);
    manager.initialize();
    assertEquals(0, manager.runTests());

    ResponseTimeStats.Summary create = stats("CRUDTester.create");
    assertEquals(100, create.count, "4 users x 25 iterations, all with unique keys");
    assertEquals(0, create.failures);
    assertEquals(0, stats("CRUDTester.verify-deleted").failures);
    assertEquals(0, InMemoryAdapter.size("testdb", "orders"));
    assertNull(StressManager.getStressManager());
  }
}
