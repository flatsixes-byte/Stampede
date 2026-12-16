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
    return config;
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
