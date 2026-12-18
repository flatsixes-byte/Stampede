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
package org.stressframework.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.stressframework.TestFiles;
import org.stressframework.command.CommandClient;
import org.stressframework.config.StressConfig;
import org.stressframework.results.ResponseTimeStats;

/** Runs a real stress test end to end with every service on an ephemeral port. */
class StressManagerTest {

  @TempDir
  Path dir;

  private String sleepTest(String name, int iterations) throws Exception {
    return TestFiles.write(dir, name,
        "<stresstest>\n"
            + "  <testtype>SleepTester</testtype>\n"
            + "  <iterations>" + iterations + "</iterations>\n"
            + "  <toscreen>false</toscreen>\n"
            + "  <logfilename>" + dir.resolve("results.log") + "</logfilename>\n"
            + "  <parameters>\n"
            + "    <param name='min-latency-ms'>1</param>\n"
            + "    <param name='max-latency-ms'>2</param>\n"
            + "  </parameters>\n"
            + "</stresstest>");
  }

  private StressConfig baseConfig() {
    StressConfig config = new StressConfig();
    config.setMinUsers(0);
    config.setMaxUsers(2);
    config.setPollIntervalMillis(50);
    config.setStatsIntervalMillis(60_000);
    config.setTelemetryPort(0);
    config.setCmdPort(0);
    config.setWatcherPort(0);
    config.setResultsDir(dir.resolve("results").toString());
    return config;
  }

  /** The one run folder made under the test's results dir. */
  private Path runFolder() throws Exception {
    try (java.util.stream.Stream<Path> s = Files.list(dir.resolve("results"))) {
      List<Path> runs = s.collect(java.util.stream.Collectors.toList());
      assertEquals(1, runs.size(), runs.toString());
      return runs.get(0);
    }
  }

  private static List<String> gunzipLines(Path file) throws Exception {
    try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
        new java.util.zip.GZIPInputStream(Files.newInputStream(file)), java.nio.charset.StandardCharsets.UTF_8))) {
      return r.lines().collect(java.util.stream.Collectors.toList());
    }
  }

  @Test
  void runsTotalUsersThenStops() throws Exception {
    StressConfig config = baseConfig();
    config.setTelemetryPort(StressConfig.DISABLED);
    config.setCmdPort(StressConfig.DISABLED);
    config.setTotalUsers(4);
    config.getTestLocations().add(sleepTest("a.xml", 5));
    config.getTestLocations().add(sleepTest("b.xml", 5));

    StressManager manager = new StressManager(config);
    manager.initialize();
    assertEquals(0, manager.runTests());

    ResponseTimeStats.Summary s = ResponseTimeStats.global().summary(SleepTester());
    assertNotNull(s);
    assertEquals(20, s.count, "4 users x 5 iterations");
    assertEquals(0, s.failures);
    List<String> log = Files.readAllLines(dir.resolve("results.log"));
    assertEquals(20, log.stream().filter(l -> l.contains(" - PASS - ")).count()
        - log.stream().filter(l -> l.contains("MESSAGE:")).count());
    assertNull(StressManager.getStressManager());
  }

  @Test
  void connectsAreLoggedWithTheirTestFile() throws Exception {
    StressConfig config = baseConfig();
    config.setCmdPort(StressConfig.DISABLED);
    config.setWatcherPort(StressConfig.DISABLED);
    config.setTotalUsers(1);
    config.getTestLocations().add(TestFiles.write(dir, "db.xml",
        "<stresstest><testtype>CRUDTester</testtype><adapter>memory</adapter>"
            + "<connection><database>shop</database></connection><target>orders</target>"
            + "<iterations>3</iterations><toscreen>false</toscreen><operation-name>orders</operation-name>"
            + "<parameters><param name='mode'>lifecycle</param></parameters>"
            + "<record><field name='_id' type='long' key='true'>${SEQ}</field></record></stresstest>"));

    StressManager manager = new StressManager(config);
    manager.initialize();
    assertEquals(0, manager.runTests());

    List<String> connects = gunzipLines(runFolder().resolve("operations.csv.gz")).stream()
        .filter(r -> r.contains(",orders.connect,")).collect(java.util.stream.Collectors.toList());
    assertFalse(connects.isEmpty());
    assertTrue(connects.stream().allMatch(r -> r.split(",")[2].equals("db.xml")), connects.toString());
  }

  private String memoryCrudTest(String name, String database, String options) throws Exception {
    return TestFiles.write(dir, name,
        "<stresstest><testtype>CRUDTester</testtype><adapter>memory</adapter>"
            + "<connection><database>" + database + "</database><options>" + options + "</options></connection>"
            + "<target>orders</target><iterations>150</iterations><toscreen>false</toscreen>"
            + "<parameters><param name='mode'>lifecycle</param></parameters>"
            + "<record><field name='_id' type='long' key='true'>${SEQ}</field></record></stresstest>");
  }

  @Test
  void theDatabaseServerIsSampledThroughTheRun() throws Exception {
    StressConfig config = baseConfig();
    config.setTelemetryPort(StressConfig.DISABLED);
    config.setCmdPort(StressConfig.DISABLED);
    config.setTotalUsers(2);
    config.setServerMetricsSeconds(0.1);
    config.getTestLocations().add(memoryCrudTest("db.xml", "sampled", "<option name='latency-ms'>2</option>"));

    StressManager manager = new StressManager(config);
    manager.initialize();
    assertEquals(0, manager.runTests());

    Path run = runFolder();
    List<String> samples = Files.readAllLines(run.resolve("server-metrics.jsonl"));
    assertTrue(samples.size() >= 3, samples.toString());
    assertTrue(samples.get(0).startsWith("{\"time\":\"") && samples.get(0).contains("\"server\":\"(no hosts)\""),
        samples.get(0));
    String last = samples.get(samples.size() - 1);
    assertTrue(last.contains("\"gauges\":{\"records.stored\":") && last.contains("\"counters\":{\"operations.done\":"),
        last);
    String summary = Files.readString(run.resolve("summary.json"));
    assertTrue(summary.contains("\"server_metrics\": [{\"server\": \"(no hosts)\", \"adapter\": \"memory\","
        + " \"interval_sec\": 0.1, \"samples\": " + samples.size() + ", \"note\": null}]"), summary);
    assertTrue(Files.readString(run.resolve("report.html")).contains("\"server\":[{\"t\":"),
        "the report has the samples");
  }

  @Test
  void aServerThatRefusesItsStatisticsGetsOneNote() throws Exception {
    StressConfig config = baseConfig();
    config.setTelemetryPort(StressConfig.DISABLED);
    config.setCmdPort(StressConfig.DISABLED);
    config.setTotalUsers(2);
    config.setServerMetricsSeconds(0.1);
    config.getTestLocations().add(memoryCrudTest("db.xml", "denied", "<option name='server-metrics'>denied</option>"));

    StressManager manager = new StressManager(config);
    manager.initialize();
    assertEquals(0, manager.runTests(), "the run carries on");

    Path run = runFolder();
    assertFalse(Files.exists(run.resolve("server-metrics.jsonl")));
    String console = Files.readString(run.resolve("console.log"));
    assertEquals(1, console.split("server metrics for", -1).length - 1, console);
    assertTrue(console.contains("not allowed to read the server's statistics (the run carries on without them)"), console);
    assertTrue(Files.readString(run.resolve("summary.json")).contains("\"samples\": 0, \"note\": \"cannot read"));
  }

  @Test
  void noSamplesWhenTurnedOff() throws Exception {
    StressConfig config = baseConfig();
    config.setTelemetryPort(StressConfig.DISABLED);
    config.setCmdPort(StressConfig.DISABLED);
    config.setTotalUsers(1);
    config.setServerMetricsSeconds(0);
    config.getTestLocations().add(memoryCrudTest("db.xml", "off", ""));

    StressManager manager = new StressManager(config);
    manager.initialize();
    assertEquals(0, manager.runTests());
    assertFalse(Files.exists(runFolder().resolve("server-metrics.jsonl")));
    assertFalse(Files.readString(runFolder().resolve("summary.json")).contains("server_metrics"));
  }

  @Test
  void everyRunGetsAResultsFolderForAnalysis() throws Exception {
    StressConfig config = baseConfig();
    config.setCmdPort(StressConfig.DISABLED);
    config.setWatcherPort(StressConfig.DISABLED);
    config.setTotalUsers(2);
    config.getTestLocations().add(TestFiles.write(dir, "quiet.xml",
        "<stresstest><testtype>SleepTester</testtype><iterations>5</iterations><toscreen>false</toscreen>"
            + "<logoption>failures</logoption><logfilename>auto</logfilename>"
            + "<parameters><param name='min-latency-ms'>1</param><param name='max-latency-ms'>2</param></parameters>"
            + "</stresstest>"));

    StressManager manager = new StressManager(config);
    manager.initialize();
    assertEquals(0, manager.runTests());

    Path run = runFolder();
    assertTrue(run.getFileName().toString().matches("\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}_stress-run"),
        run.toString());

    List<String> ops = gunzipLines(run.resolve("operations.csv.gz"));
    assertEquals("time,thread,test,operation,result,service_ms,response_ms,info", ops.get(0));
    List<String> rows = ops.subList(1, ops.size());
    assertEquals(10, rows.size(), "every operation, although logoption is failures: " + rows);
    assertTrue(rows.stream().allMatch(r -> r.matches("[-0-9T:.]+,[01],quiet\\.xml,SleepTester,PASS,\\d+\\.\\d{3},,")),
        rows.toString());

    String summary = Files.readString(run.resolve("summary.json"));
    assertTrue(summary.contains("\"operation\":\"SleepTester\"") && summary.contains("\"count\":10"), summary);
    assertTrue(summary.contains("\"ended\"") && summary.contains("\"stalls\""), summary);
    assertTrue(Files.readAllLines(run.resolve("summary.csv")).get(1).startsWith("SleepTester,false,10,0,0,"));

    List<String> telemetry = Files.readAllLines(run.resolve("telemetry.jsonl"));
    assertFalse(telemetry.isEmpty());
    assertTrue(telemetry.get(telemetry.size() - 1).contains("\"stats.SleepTester.count\":\"10\""),
        telemetry.toString());

    assertEquals("time,event,thread,test,operation,running_ms,detail",
        Files.readAllLines(run.resolve("events.csv")).get(0));
    List<String> log = Files.readAllLines(run.resolve("results.log"));
    assertTrue(log.get(0).contains("RUN START stress-run"), log.get(0));
    assertTrue(log.get(log.size() - 1).contains("RUN END stress-run"), log.toString());
    assertTrue(Files.readString(run.resolve("console.log")).contains("results for this run"));
    assertTrue(Files.readString(run.resolve("report.html")).contains("\"operation\":\"SleepTester\""),
        "the report is written at the end with the run's data");
  }

  private String profiledTest(String name, String load) throws Exception {
    return TestFiles.write(dir, name,
        "<stresstest><testtype>SleepTester</testtype><toscreen>false</toscreen>" + load
            + "<parameters><param name='min-latency-ms'>1</param><param name='max-latency-ms'>2</param></parameters>"
            + "</stresstest>");
  }

  @Test
  void aLoadProfileIsSharedByTheUsersAndEndsTheRun() throws Exception {
    StressConfig config = baseConfig();
    config.setTelemetryPort(StressConfig.DISABLED);
    config.setCmdPort(StressConfig.DISABLED);
    config.setMinUsers(3);
    config.setMaxUsers(3);
    config.setTotalUsers(1_000_000); // the profile, not the user count, ends the run
    config.getTestLocations().add(profiledTest("profiled.xml", "<load arrivals='even'>"
        + "<stage duration='1' rate='100'/><stage duration='1' rate='200'/></load>"));

    long start = System.nanoTime();
    StressManager manager = new StressManager(config);
    manager.initialize();
    assertEquals(0, manager.runTests());
    double seconds = (System.nanoTime() - start) / 1e9;

    ResponseTimeStats.Summary s = ResponseTimeStats.global().summary(SleepTester());
    assertEquals(300, s.count, 2, "100 + 200 operations in total across 3 users, not per user");
    assertTrue(s.isPaced(), "response times are measured from the schedule");
    assertTrue(seconds < 10, "ended with the profile after " + seconds + " s");
    List<String> events = Files.readAllLines(runFolder().resolve("events.csv"));
    assertEquals(2, events.stream().filter(l -> l.contains(",STAGE,")).count(), events.toString());
    assertTrue(events.stream().anyMatch(l -> l.contains("200/s | SleepTester stage 2 of 2: hold 200/s for 1s")),
        events.toString());
  }

  @Test
  void aBreakingPointSearchFindsTheHighestRateHeld() throws Exception {
    StressConfig config = baseConfig();
    config.setTelemetryPort(StressConfig.DISABLED);
    config.setCmdPort(StressConfig.DISABLED);
    config.setMinUsers(1);
    config.setMaxUsers(1); // one user sleeping 1-2 ms per operation manages at most ~700/s
    config.setTotalUsers(1_000_000);
    config.getSlos().add(new org.stressframework.results.Slo("SleepTester").limit("max-failures", "0"));
    config.getTestLocations().add(profiledTest("search.xml", "<load arrivals='even'>"
        + "<search start='50' step='100%' step-duration='1s' settle='0.2s' max-rate='6400'/></load>"));

    long start = System.nanoTime();
    StressManager manager = new StressManager(config);
    manager.initialize();
    assertEquals(0, manager.runTests(), "finding the breaking point is the result, not a failure");
    double seconds = (System.nanoTime() - start) / 1e9;

    String summary = Files.readString(runFolder().resolve("summary.json"));
    java.util.regex.Matcher m = java.util.regex.Pattern
        .compile("\"held_rate\": (\\d+), \"broke_at_rate\": (\\d+)").matcher(summary);
    assertTrue(m.find(), summary);
    double held = Double.parseDouble(m.group(1));
    double broke = Double.parseDouble(m.group(2));
    assertTrue(held >= 100 && broke == held * 2, "held " + held + "/s, broke at " + broke + "/s: " + summary);
    assertTrue(broke <= 3200, "one user cannot keep up with " + broke + "/s: " + summary);
    assertTrue(summary.contains("\"outcome\": \"BREAKING POINT: SleepTester held "), summary);
    assertTrue(summary.contains("kept up with only"), summary);
    assertTrue(seconds < 15, "the run stops at the break, not at max-rate: " + seconds + " s");
    List<String> events = Files.readAllLines(runFolder().resolve("events.csv"));
    assertTrue(events.stream().anyMatch(l -> l.contains(",STEP,") && l.contains("50/s PASS")), events.toString());
    assertTrue(events.stream().anyMatch(l -> l.contains(",STEP,") && l.contains("FAIL")), events.toString());
  }

  @Test
  void aSearchWithoutABreakSaysSo() throws Exception {
    StressConfig config = baseConfig();
    config.setTelemetryPort(StressConfig.DISABLED);
    config.setCmdPort(StressConfig.DISABLED);
    config.setMinUsers(2);
    config.setMaxUsers(2);
    config.setTotalUsers(1_000_000);
    config.getTestLocations().add(profiledTest("easy.xml", "<load arrivals='even'>"
        + "<search start='20' step='20' step-duration='1s' max-rate='40'/></load>"));

    StressManager manager = new StressManager(config);
    manager.initialize();
    assertEquals(0, manager.runTests());

    String summary = Files.readString(runFolder().resolve("summary.json"));
    assertTrue(summary.contains("\"held_rate\": 40, \"broke_at_rate\": null"), summary);
    assertTrue(summary.contains("\"outcome\": \"NO BREAKING POINT"), summary);
  }

  @Test
  void aSearchStepFailsOnTheSlos() throws Exception {
    StressConfig config = baseConfig();
    config.setTelemetryPort(StressConfig.DISABLED);
    config.setCmdPort(StressConfig.DISABLED);
    config.setMinUsers(2);
    config.setMaxUsers(2);
    config.setTotalUsers(1_000_000);
    config.getSlos().add(new org.stressframework.results.Slo("SleepTester").limit("p99-ms", "0.5")); // sleeps 1-2 ms
    config.getTestLocations().add(profiledTest("search-slo.xml", "<load arrivals='even'>"
        + "<search start='20' step='20' step-duration='1s' max-rate='100'/></load>"));

    StressManager manager = new StressManager(config);
    manager.initialize();
    assertEquals(0, manager.runTests());

    String summary = Files.readString(runFolder().resolve("summary.json"));
    assertTrue(summary.contains("\"held_rate\": null") && summary.contains("\"broke_at_rate\": 20"), summary);
    assertTrue(summary.contains("SleepTester p99-ms") && summary.contains("no step held"), summary);
  }

  @Test
  void theWarmUpIsLeftOutOfTheStatisticsButLogged() throws Exception {
    StressConfig config = baseConfig();
    config.setTelemetryPort(StressConfig.DISABLED);
    config.setCmdPort(StressConfig.DISABLED);
    config.setMinUsers(2);
    config.setTotalUsers(2);
    config.setWarmUpSeconds(1);
    config.getTestLocations().add(profiledTest("warm.xml", "<load arrivals='even'><stage duration='2' rate='100'/></load>"));

    StressManager manager = new StressManager(config);
    manager.initialize();
    assertEquals(0, manager.runTests());

    long counted = ResponseTimeStats.global().summary(SleepTester()).count;
    assertTrue(counted > 70 && counted < 130, "only the second after the warm-up: " + counted);
    Path run = runFolder();
    assertEquals(200, gunzipLines(run.resolve("operations.csv.gz")).size() - 1, 2, "every operation is still logged");
    assertTrue(Files.readString(run.resolve("events.csv")).contains(",WARM-UP END,"));
    assertTrue(Files.readString(run.resolve("summary.json")).contains("\"warm_up_sec\": \"1\""));
  }

  @Test
  void missedSlosFailTheRunWithExitCodeThree() throws Exception {
    StressConfig config = baseConfig();
    config.setTelemetryPort(StressConfig.DISABLED);
    config.setCmdPort(StressConfig.DISABLED);
    config.setTotalUsers(1);
    config.getTestLocations().add(sleepTest("a.xml", 5));
    config.getSlos().add(new org.stressframework.results.Slo("SleepTester").limit("max-failures", "0"));
    config.getSlos().add(new org.stressframework.results.Slo("SleepTester").limit("p50-ms", "0.001"));

    StressManager manager = new StressManager(config);
    manager.initialize();
    assertEquals(StressManager.EXIT_SLO_FAILED, manager.runTests());

    String summary = Files.readString(runFolder().resolve("summary.json"));
    assertTrue(summary.contains("\"slo_passed\": false"), summary);
    assertTrue(summary.matches("(?s).*\"metric\": \"max-failures\"[^}]*\"passed\": \"true\".*"), summary);
    assertTrue(summary.matches("(?s).*\"metric\": \"p50-ms\"[^}]*\"passed\": \"false\".*"), summary);
  }

  @Test
  void aFixedResultsLogIsSavedAsideNotAppendedTo() throws Exception {
    Path fixed = dir.resolve("fixed.log");
    Files.writeString(fixed, "an earlier run\n");
    StressConfig config = baseConfig();
    config.setTelemetryPort(StressConfig.DISABLED);
    config.setCmdPort(StressConfig.DISABLED);
    config.setTotalUsers(1);
    config.setResultsLogfile(fixed.toString());
    config.getTestLocations().add(sleepTest("a.xml", 2));

    StressManager manager = new StressManager(config);
    manager.initialize();
    assertEquals(0, manager.runTests());

    assertFalse(Files.readString(fixed).contains("an earlier run"), "the new run starts a fresh file");
    try (java.util.stream.Stream<Path> s = Files.list(dir)) {
      assertTrue(s.anyMatch(p -> p.getFileName().toString().matches("fixed-\\d{4}-.*\\.log")), "old one saved");
    }
  }

  @Test
  void controlPortTelemetryAndWatcherWorkDuringRun() throws Exception {
    StressConfig config = baseConfig();
    config.getTestLocations().add(sleepTest("long.xml", 1_000_000));

    StressManager manager = new StressManager(config);
    manager.initialize();
    Thread runner = new Thread(manager::runTests);
    runner.start();

    try {
      waitFor(() -> manager.getThreadManager().getCurrRunning() == 2, 5000);

      int cmdPort = manager.getCommandProcessor().getPort();
      try (CommandClient client = new CommandClient("localhost", cmdPort)) {
        client.connect();
        String status = client.sendCommand("status", 500);
        assertTrue(status.contains("StressManager:"), status);
        assertTrue(status.contains("ThreadManager:"), status);
        String maxUsers = client.sendCommand("minusers 1", 300);
        assertTrue(maxUsers.contains("minUsers 1"), maxUsers);
      }

      int httpPort = manager.getTelemetryWatcher().getHttpPort();
      HttpClient http = HttpClient.newHttpClient();
      waitFor(() -> get(http, httpPort, "/telemetry.json").contains("testthread.1.counter"), 5000);
      String json = get(http, httpPort, "/telemetry.json");
      assertTrue(json.contains("\"StressManager.minusers\":\"1\""), json);
      String threads = get(http, httpPort, "/TelemetryList");
      assertTrue(threads.contains("SleepTester"), threads);
      waitFor(() -> get(http, httpPort, "/metrics").contains("\nstampede_users_min 1\n"), 5000);
      HttpResponse<String> metrics = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + httpPort + "/metrics"))
          .build(), HttpResponse.BodyHandlers.ofString());
      assertEquals("text/plain; version=0.0.4; charset=utf-8", metrics.headers().firstValue("Content-Type").orElse(""));
      assertTrue(metrics.body().contains("# TYPE stampede_users_running gauge\nstampede_users_running 2\n"), metrics.body());

      try (CommandClient client = new CommandClient("localhost", cmdPort)) {
        client.connect();
        client.sendCommand("shutdown", 200);
      }
      runner.join(10_000);
      assertFalse(runner.isAlive(), "manager should stop after shutdown command");
      assertTrue(ResponseTimeStats.global().summary(SleepTester()).count > 0);
    } finally {
      manager.requestShutdown();
      runner.join(10_000);
    }
  }

  /** Counts scheduled firings. */
  public static class CountingScheduleTester extends org.stressframework.schedule.ScheduleStressTester {
    static final java.util.concurrent.atomic.AtomicInteger FIRINGS = new java.util.concurrent.atomic.AtomicInteger();

    @Override
    public String getTestType() {
      return "CountingSchedule";
    }

    @Override
    public void runTest() {
      FIRINGS.incrementAndGet();
    }
  }

  /** Regression: scheduled tests must keep firing while started users are still running. */
  @Test
  void scheduledTestsFireWhileLoadWindsDown() throws Exception {
    StressConfig config = baseConfig();
    config.setTelemetryPort(StressConfig.DISABLED);
    config.setCmdPort(StressConfig.DISABLED);
    config.setTotalUsers(1);
    config.setMaxUsers(1);
    // one user, started immediately, runs for ~2.5s
    config.getTestLocations().add(TestFiles.write(dir, "slow.xml",
        "<stresstest><testtype>SleepTester</testtype><iterations>50</iterations><toscreen>false</toscreen>"
            + "<parameters><param name='min-latency-ms'>50</param><param name='max-latency-ms'>50</param></parameters>"
            + "</stresstest>"));
    config.getScheduleLocations().add(TestFiles.write(dir, "sched.xml",
        "<stresstest><testtype>" + CountingScheduleTester.class.getName() + "</testtype>"
            + "<trigger><interval>1</interval><start-delay>1</start-delay></trigger></stresstest>"));

    StressManager manager = new StressManager(config);
    manager.initialize();
    assertEquals(0, manager.runTests());
    assertTrue(CountingScheduleTester.FIRINGS.get() >= 1,
        "scheduled test never fired; firings=" + CountingScheduleTester.FIRINGS.get());
  }

  private static String SleepTester() {
    return org.stressframework.examples.SleepTester.TEST_TYPE;
  }

  private static String get(HttpClient http, int port, String path) {
    try {
      return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
          HttpResponse.BodyHandlers.ofString()).body();
    } catch (Exception e) {
      return "";
    }
  }

  interface Condition {
    boolean met() throws Exception;
  }

  private static void waitFor(Condition c, long timeoutMillis) throws Exception {
    long deadline = System.currentTimeMillis() + timeoutMillis;
    while (!c.met()) {
      if (System.currentTimeMillis() > deadline) {
        throw new AssertionError("condition not met within " + timeoutMillis + "ms");
      }
      Thread.sleep(50);
    }
  }
}
