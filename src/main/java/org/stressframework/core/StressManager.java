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

import java.io.File;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.time.Duration;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;

import org.stressframework.command.CommandHandler;
import org.stressframework.command.CommandProcessor;
import org.stressframework.config.StressConfig;
import org.stressframework.config.StressTestProperties;
import org.stressframework.connection.ConnectionDataManager;
import org.stressframework.results.ResponseTimeStats;
import org.stressframework.results.ResultsLogger;
import org.stressframework.results.ResultsLoggers;
import org.stressframework.results.RunResults;
import org.stressframework.results.Slo;
import org.stressframework.schedule.StressScheduler;
import org.stressframework.telemetry.TelemetryServer;
import org.stressframework.telemetry.TelemetryWatcher;
import org.stressframework.util.PathExpander;
import org.stressframework.util.TimeUtils;
import org.stressframework.validation.ValidationManager;

/**
 * Runs a stress test described by a {@link StressConfig}.
 *
 * <p>Keeps between {@code min-users} and {@code max-users} test threads
 * running: whenever the number running drops to {@code min-users} it starts
 * enough threads to get back to {@code max-users}, cycling through the
 * configured test files in order. The run ends when {@code total-users}
 * threads have been started, {@code max-minutes} elapse, or a
 * {@code shutdown} command arrives; it then waits for running threads.
 *
 * <p>Around the load it runs the command port, telemetry server, telemetry
 * watcher (HTTP), validation pool and the Quartz scheduler for scheduled
 * tests. Any {@code setup-locations} tests run to completion first.
 */
public class StressManager implements CommandHandler {

  private static volatile StressManager current;

  private final StressConfig config;
  private final List<String> testFiles = new CopyOnWriteArrayList<>();
  private final AtomicInteger usersStarted = new AtomicInteger();
  private final long startupTime = System.currentTimeMillis();

  private volatile int minUsers;
  private volatile int maxUsers;
  private volatile boolean doShutdown = false;
  private int nextTestToStart = 0;
  private long loadStartNanos;
  private boolean warmingUp;
  /** The breaking-point search, when a test's load profile is a {@code <search>}. */
  private BreakingPointSearch search;
  private int lastCurrentRunning = -1;
  private long lastStatsMillis = System.currentTimeMillis();

  private ThreadManager threadMgr;
  private TelemetryServer telemetryServer;
  private CommandProcessor cmdProcessor;
  private TelemetryWatcher telemetryWatcher;
  private ValidationManager validationMgr;
  private StressScheduler scheduler;
  private ResultsLogger runLog;
  private RunResults run;

  public StressManager(StressConfig config) {
    this.config = config;
    this.minUsers = config.getMinUsers();
    this.maxUsers = Math.max(1, config.getMaxUsers());
    this.testFiles.addAll(config.getTestLocations());
  }

  /** The manager currently running, or null. */
  public static StressManager getStressManager() {
    return current;
  }

  public ThreadManager getThreadManager() {
    return threadMgr;
  }

  public TelemetryServer getTelemetryServer() {
    return telemetryServer;
  }

  public CommandProcessor getCommandProcessor() {
    return cmdProcessor;
  }

  public TelemetryWatcher getTelemetryWatcher() {
    return telemetryWatcher;
  }

  public ValidationManager getValidationManager() {
    return validationMgr;
  }

  /** Starts every supporting service. Call before {@link #runTests()}. */
  public void initialize() throws Exception {
    current = this;
    TesterRegistry.initialize();

    startRunResults();

    if (config.getConnectLocation() != null) {
      ConnectionDataManager.initialize(config.getConnectLocation());
    }

    if (config.getTelemetryPort() != StressConfig.DISABLED) {
      telemetryServer = new TelemetryServer(config.getTelemetryPort());
      telemetryServer.start();
      StressContext.setTelemetry(telemetryServer);
    }

    StallWatchdog watchdog = new StallWatchdog();
    watchdog.setDefaultMaxMillis(config.getMaxTimeMillis());
    watchdog.setAbandonAfterMillis(config.getAbandonAfterMillis());
    watchdog.setMaxAbandoned(config.getMaxAbandoned());
    StressContext.setStallWatchdog(watchdog);
    run.setExtraSummary(() -> stallCounts(watchdog));

    threadMgr = new ThreadManager(maxUsers);
    if (config.getOutputIntervalSeconds() > 0) {
      threadMgr.setOutputInterval(config.getOutputIntervalSeconds());
    }

    validationMgr = new ValidationManager(config.getValidationThreads());
    StressContext.setValidationManager(validationMgr);

    if (config.getCmdPort() != StressConfig.DISABLED) {
      cmdProcessor = new CommandProcessor(config.getCmdPort());
      if (config.getCmdBindAddress() != null) {
        cmdProcessor.setBindAddress(InetAddress.getByName(config.getCmdBindAddress()));
      }
      cmdProcessor.addHandler(this);
      cmdProcessor.addHandler(threadMgr);
      cmdProcessor.addHandler(validationMgr);
      if (telemetryServer != null) {
        cmdProcessor.addHandler(telemetryServer);
      }
      cmdProcessor.start();
      StressContext.setCommandProcessor(cmdProcessor);
    }

    // known from the start, so the Control page can show them while setup runs
    publish("StressManager.minusers", Integer.toString(minUsers));
    publish("StressManager.maxusers", Integer.toString(maxUsers));

    if (telemetryServer != null && config.getWatcherPort() != StressConfig.DISABLED) {
      telemetryWatcher = new TelemetryWatcher(telemetryServer);
      telemetryWatcher.setHttpPort(config.getWatcherPort());
      // refresh the pages as often as the stats are published
      telemetryWatcher.setRefreshSeconds((int) Math.max(2, config.getStatsIntervalMillis() / 1000));
      telemetryWatcher.setTestFiles(() -> new java.util.ArrayList<>(testFiles));
      if (run != null) {
        telemetryWatcher.setResultsDir(run.getDir().getParent());
        telemetryWatcher.setCurrentRun(run.getDir());
      }
      telemetryWatcher.initialize();
      if (cmdProcessor != null) {
        cmdProcessor.addHandler(telemetryWatcher);
        telemetryWatcher.setCommandProcessor(cmdProcessor);
      }
    }

    if (!config.getScheduleLocations().isEmpty()) {
      scheduler = new StressScheduler();
      List<String> schedules = config.getScheduleLocations();
      for (int i = 0; i < schedules.size(); i++) {
        scheduler.schedule(schedules.get(i), i);
      }
      scheduler.start();
    }

    ResponseTimeStats.global().reset();
    publish("StressManager.starttime", new Date(startupTime).toString());
  }

  /** Runs each setup test to completion, one at a time. */
  protected void runSetupTests() throws InterruptedException {
    List<String> setups = config.getSetupLocations();
    for (int i = 0; i < setups.size() && !doShutdown; i++) {
      System.out.println("running setup test " + setups.get(i));
      TestRunner runner = new TestRunner(setups.get(i), -1 - i);
      runner.start();
      runner.awaitDone(0);
      if (runner.isAbandoned()) {
        throw new IllegalStateException("setup test stalled and was abandoned: " + setups.get(i));
      }
      if (runner.getFailure() != null) {
        throw new IllegalStateException("setup test failed: " + setups.get(i), runner.getFailure());
      }
    }
  }

  /**
   * Runs the stress test until it ends, then shuts down every service.
   *
   * @return 0 on normal completion, 1 if the run failed (e.g. a setup test failed)
   */
  public int runTests() {
    int exitCode = 0;
    long start = System.currentTimeMillis();
    long poll = Math.max(10L, config.getPollIntervalMillis());
    try {
      runSetupTests();
      loadStartNanos = System.nanoTime();
      warmingUp = config.getWarmUpSeconds() > 0;
      search = findSearch();
      if (search != null) {
        search.start();
      }
      startNextUserSet(maxUsers);
      System.out.println("Started The Tests");
      if (warmingUp) {
        System.out.println("warming up for " + config.getWarmUpSeconds() + " s: statistics start after that");
      }

      while (!doShutdown && usersStarted.get() < config.getTotalUsers()) {
        Thread.sleep(untilNextCheck(poll));
        checkWarmUp();
        tickSearch();
        if (allLoadProfilesFinished()) {
          System.out.println("every test's load profile has ended");
          break;
        }
        int running = updateRunning();
        threadMgr.reapFinished();
        if (!doShutdown && maxUsers - running > 0 && running <= minUsers) {
          startNextUserSet(maxUsers - running);
        } else {
          System.out.println(TimeUtils.logTimestamp() + " Currently running " + running + " MinUsers " + minUsers);
        }
        maybePublishStats(false);

        long minutes = (System.currentTimeMillis() - start) / 60_000L;
        if (minutes >= config.getMaxMinutes()) {
          System.out.println("shutting down:  maxMinutes reached " + config.getMaxMinutes());
          requestShutdown();
        }
      }

      // wind down: let running threads finish; scheduled tests keep
      // firing while load is still being applied
      while (updateRunning() > 0) {
        checkWarmUp();
        tickSearch();
        threadMgr.reapFinished();
        System.out.println(TimeUtils.logTimestamp() + " waiting for " + lastCurrentRunning + " running test(s)");
        maybePublishStats(false);
        Thread.sleep(untilNextCheck(poll));
      }
      threadMgr.reapFinished();
      if (scheduler != null) {
        scheduler.shutdown(false);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      threadMgr.stopAllTests();
    } catch (RuntimeException e) {
      exitCode = 1;
      System.out.println("StressManager stopped: " + e.getMessage());
      e.printStackTrace();
      threadMgr.stopAllTests();
    } finally {
      maybePublishStats(true);
      if (search != null) {
        // a search's SLOs are judged step by step; finding the break is its result, not a failure
        search.tick(System.nanoTime());
        search.finish(run);
      } else if (!checkSlos() && exitCode == 0) {
        exitCode = EXIT_SLO_FAILED;
      }
      shutdownServices();
    }
    System.out.println(exitCode == 0 ? "StressManager has completed"
        : exitCode == EXIT_SLO_FAILED ? "StressManager has completed, but SLOs failed" : "StressManager failed");
    return exitCode;
  }

  private int updateRunning() {
    int running = threadMgr.getCurrRunning();
    if (running != lastCurrentRunning) {
      lastCurrentRunning = running;
      publish("StressManager.current_running", Integer.toString(running));
    }
    return running;
  }

  /** Starts up to {@code count} users, cycling through the test files. */
  void startNextUserSet(int count) {
    if (testFiles.isEmpty()) {
      System.out.println("no stress-tests configured");
      return;
    }
    int passed = 0;
    for (int i = 0; i < count && !doShutdown && usersStarted.get() < config.getTotalUsers(); i++) {
      String file;
      synchronized (this) {
        if (nextTestToStart >= testFiles.size()) {
          nextTestToStart = 0;
        }
        file = testFiles.get(nextTestToStart++);
      }
      if (StressContext.isLoadFinished(PathExpander.expand(file))) {
        // its load profile has ended: no more users for it
        if (++passed >= testFiles.size()) {
          break;
        }
        i--;
        continue;
      }
      if (!threadMgr.addUser(file)) {
        break;
      }
      passed = 0;
      usersStarted.incrementAndGet();
    }
    publish("StressManager.nextTestToStart", Integer.toString(nextTestToStart));
    publish("StressManager.users_started", Integer.toString(usersStarted.get()));
    publish("StressManager.minusers", Integer.toString(minUsers));
    publish("StressManager.maxusers", Integer.toString(maxUsers));
  }

  /** Stops all tests and ends the run (the polite alternative to System.exit). */
  public void requestShutdown() {
    minUsers = 0;
    doShutdown = true;
    System.out.println("handling shutdown request");
    if (runLog != null) {
      runLog.logMessage("handling shutdown request");
    }
    if (threadMgr != null) {
      threadMgr.stopAllTests();
    }
    if (scheduler != null) {
      scheduler.shutdown(false);
    }
  }

  public boolean isShutdownRequested() {
    return doShutdown;
  }

  /** Adds a test file to the rotation. */
  public void addTestLocation(String testFile) {
    if (testFile != null) {
      testFiles.add(testFile);
    }
  }

  /** True when every test file has a load profile and all of them have ended. */
  private boolean allLoadProfilesFinished() {
    for (String file : testFiles) {
      if (!StressContext.isLoadFinished(PathExpander.expand(file))) {
        return false;
      }
    }
    return !testFiles.isEmpty();
  }

  /** The poll interval, shortened so the warm-up ends, and search steps are judged, on time. */
  private long untilNextCheck(long poll) {
    long wait = poll;
    long now = System.nanoTime();
    if (warmingUp) {
      wait = Math.min(wait, (loadStartNanos + config.getWarmUpSeconds() * 1_000_000_000L - now) / 1_000_000L);
    }
    long wake = search == null ? -1 : search.nextWakeNanos();
    if (wake > 0) {
      wait = Math.min(wait, (wake - now) / 1_000_000L + 1);
    }
    return Math.max(10L, wait);
  }

  /** The test whose load profile is a breaking-point {@code <search>}, or null; at most one may have one. */
  private BreakingPointSearch findSearch() {
    BreakingPointSearch found = null;
    for (String file : testFiles) {
      String path = PathExpander.expand(file);
      TestData td;
      try {
        td = new TestData(path);
      } catch (Exception e) {
        continue; // the tester reports it when it starts
      }
      LoadProfile p = td.getLoadProfile();
      if (p == null || p.getSearch() == null) {
        continue;
      }
      if (found != null) {
        throw new IllegalStateException("only one test may have a breaking-point <search>: " + file);
      }
      String op = td.getOperationName() != null ? td.getOperationName() : td.getTestType();
      found = new BreakingPointSearch(path, op, p, config.getSlos(), msg -> {
        System.out.println(msg);
        if (runLog != null) {
          runLog.logMessage(msg);
        }
      });
    }
    return found;
  }

  /** Judges search steps that are due; stops the run at the breaking point. */
  private void tickSearch() {
    if (search == null) {
      return;
    }
    search.tick(System.nanoTime());
    if (search.isBroken() && !doShutdown) {
      System.out.println("breaking point found: stopping the run");
      requestShutdown();
    }
  }

  /** Ends the warm-up when it is over: the statistics start again from then. */
  private void checkWarmUp() {
    long elapsedNanos = System.nanoTime() - loadStartNanos;
    if (!warmingUp || elapsedNanos < config.getWarmUpSeconds() * 1_000_000_000L) {
      return;
    }
    warmingUp = false;
    ResponseTimeStats.global().reset();
    String what = "warm-up over after " + config.getWarmUpSeconds() + " s: statistics start now;"
        + " earlier operations are still in operations.csv.gz";
    System.out.println(what);
    if (runLog != null) {
      runLog.logMessage(what);
    }
    RunResults.logEvent("WARM-UP END", "", "", "", elapsedNanos, what);
    if (run != null) {
      run.putInfo("warm_up_sec", Long.toString(config.getWarmUpSeconds()));
    }
    publish("StressManager.warm_up", "over");
  }

  /** Exit code of a run that completed but missed one or more of its SLOs. */
  public static final int EXIT_SLO_FAILED = 3;

  /**
   * Checks the config's SLOs against the final statistics, prints and logs
   * each result and saves them with the run.
   *
   * @return true if there are none or all passed
   */
  private boolean checkSlos() {
    if (config.getSlos().isEmpty()) {
      return true;
    }
    List<Slo.SloResult> results = Slo.checkAll(config.getSlos(), ResponseTimeStats.global().summaries());
    boolean passed = Slo.allPassed(results);
    String heading = "SLO " + (passed ? "PASSED" : "FAILED") + ": "
        + results.stream().filter(r -> r.passed).count() + " of " + results.size() + " limits met";
    System.out.println(heading);
    if (runLog != null) {
      runLog.logMessage(heading);
    }
    for (Slo.SloResult r : results) {
      System.out.println("  " + r);
      if (runLog != null) {
        runLog.logMessage("SLO " + r);
      }
    }
    if (run != null) {
      run.setSloResults(results);
      run.putInfo("slo_passed", Boolean.toString(passed));
    }
    publish("StressManager.slo_passed", Boolean.toString(passed));
    return passed;
  }

  private void maybePublishStats(boolean force) {
    long now = System.currentTimeMillis();
    if (!force && now - lastStatsMillis < config.getStatsIntervalMillis()) {
      return;
    }
    lastStatsMillis = now;
    Map<String, ResponseTimeStats.Summary> summaries = ResponseTimeStats.global().summaries();
    Map<String, String> published = new java.util.TreeMap<>();
    for (ResponseTimeStats.Summary s : summaries.values()) {
      String prefix = "stats." + s.operation + ".";
      put(published, prefix + "count", Long.toString(s.count));
      put(published, prefix + "failures", Long.toString(s.failures));
      if (s.skipped > 0) {
        put(published, prefix + "skipped", Long.toString(s.skipped));
      }
      // headline figures: response times for rate-paced operations, service times otherwise
      put(published, prefix + "mean_ms", ResponseTimeStats.formatMillis(s.mean));
      put(published, prefix + "p50_ms", ResponseTimeStats.formatMillis(s.p50));
      put(published, prefix + "p95_ms", ResponseTimeStats.formatMillis(s.p95));
      put(published, prefix + "p99_ms", ResponseTimeStats.formatMillis(s.p99));
      put(published, prefix + "p999_ms", ResponseTimeStats.formatMillis(s.p999));
      put(published, prefix + "max_ms", ResponseTimeStats.formatMillis(s.max));
      put(published, prefix + "throughput_per_sec", String.format("%.2f", s.throughputPerSecond));
      if (s.isPaced()) {
        put(published, prefix + "paced", "true");
        put(published, prefix + "svc_p50_ms", ResponseTimeStats.formatMillis(s.service.p50));
        put(published, prefix + "svc_p99_ms", ResponseTimeStats.formatMillis(s.service.p99));
        put(published, prefix + "svc_max_ms", ResponseTimeStats.formatMillis(s.service.max));
      }
      System.out.println("STATS " + s);
      if (runLog != null) {
        runLog.logMessage("STATS " + s);
      }
    }
    if (run != null) {
      // the telemetry data (response times, counts, stalls) as a timeline, apart from the results log
      run.appendTelemetry(telemetryServer != null ? telemetryServer.snapshot() : published);
      run.writeSummary();
    }
  }

  /** Publishes a stats value and keeps it for the run's telemetry timeline. */
  private void put(Map<String, String> published, String key, String value) {
    published.put(key, value);
    publish(key, value);
  }

  /**
   * Makes this run's results folder, points the results log at it (or saves
   * an existing configured log aside) and writes the run header.
   */
  private void startRunResults() throws java.io.IOException {
    String configFile = config.getSourceFile();
    String name = configFile == null ? "stress-run" : new File(configFile).getName();
    run = RunResults.start(config.getResultsDir() != null ? config.getResultsDir() : RunResults.defaultResultsDir(),
        name, config.isOperationsLog());
    // database connections sample their server through the run (see DatabaseAdapter.serverMetrics)
    org.stressframework.results.ServerSample.clear();
    StressContext.setServerMetricsSeconds(config.getServerMetricsSeconds());
    if (config.getResultsLogfile() != null) {
      ResultsLoggers.saveExisting(config.getResultsLogfile());
      ResultsLoggers.setDefaultLogFile(config.getResultsLogfile());
    } else {
      ResultsLoggers.setDefaultLogFile(run.getDir().resolve("results.log").toString());
    }
    runLog = ResultsLoggers.getDefault();
    run.putInfo("stress_config", configFile);
    run.putInfo("results_log", ResultsLoggers.getDefaultLogFile());
    run.putInfo("host", hostName());
    run.putInfo("java", System.getProperty("java.version"));
    run.putInfo("min_users", Integer.toString(config.getMinUsers()));
    run.putInfo("max_users", Integer.toString(config.getMaxUsers()));
    run.putInfo("max_minutes", config.getMaxMinutes() == Integer.MAX_VALUE ? "" : Integer.toString(config.getMaxMinutes()));
    run.putInfo("max_time_ms", Long.toString(config.getMaxTimeMillis()));
    run.putInfo("abandon_after_ms", Long.toString(config.getAbandonAfterMillis()));
    run.putInfo("stats_interval_ms", Long.toString(config.getStatsIntervalMillis()));
    StringBuilder header = new StringBuilder("RUN START ").append(run.getName());
    for (Map.Entry<String, String> e : run.getInfo().entrySet()) {
      if (!"name".equals(e.getKey()) && e.getValue() != null && !e.getValue().isEmpty()) {
        header.append(' ').append(e.getKey()).append('=').append(e.getValue());
      }
    }
    runLog.logMessage(header.toString());
    System.out.println("results for this run: " + run.getDir().toAbsolutePath());
  }

  private static Map<String, String> stallCounts(StallWatchdog w) {
    Map<String, String> m = new java.util.LinkedHashMap<>();
    m.put("stalled", Long.toString(w.getStalledCount()));
    m.put("abandoned", Long.toString(w.getAbandonedCount()));
    m.put("abandoned_still_stuck", Long.toString(w.getAbandonedNowCount()));
    m.put("recovered", Long.toString(w.getRecoveredCount()));
    return m;
  }

  private static String hostName() {
    try {
      return InetAddress.getLocalHost().getHostName();
    } catch (java.io.IOException e) {
      return "unknown";
    }
  }

  private void finishRunResults() {
    if (run == null) {
      return;
    }
    if (runLog != null) {
      runLog.logMessage("RUN END " + run.getName() + " ended=" + TimeUtils.isoTimestamp(System.currentTimeMillis())
          + " uptime=" + uptime() + " results=" + run.getDir().toAbsolutePath());
    }
    System.out.println("results for this run: " + run.getDir().toAbsolutePath());
    run.close();
    run = null;
  }

  private void shutdownServices() {
    if (scheduler != null) {
      scheduler.shutdown(true);
    }
    if (validationMgr != null) {
      validationMgr.shutdown(60_000L);
    }
    if (telemetryWatcher != null) {
      telemetryWatcher.shutdown();
    }
    if (cmdProcessor != null) {
      cmdProcessor.stop();
    }
    if (telemetryServer != null) {
      telemetryServer.shutdown();
    }
    finishRunResults();
    StressContext.reset();
    ResultsLoggers.closeAll();
    if (current == this) {
      current = null;
    }
  }

  private void publish(String key, String value) {
    if (telemetryServer != null) {
      telemetryServer.sendTelemetry(key, value);
    }
  }

  // ------------------------------------------------------------ commands

  @Override
  public void handleCmd(String cmd, String line, PrintWriter out) {
    switch (cmd) {
      case "status":
        out.print("StressManager:\r\n");
        out.print("start time:  " + new Date(startupTime) + "\r\n");
        out.print("uptime:  " + uptime() + "\r\n");
        out.print("minUsers:  " + minUsers + "\r\n");
        out.print("maxUsers:  " + maxUsers + "\r\n");
        out.print("usersStarted:  " + usersStarted.get() + "\r\n");
        if (config.getTotalUsers() != Integer.MAX_VALUE) {
          out.print("totalUsers:  " + config.getTotalUsers() + "\r\n");
        }
        if (config.getMaxMinutes() != Integer.MAX_VALUE) {
          out.print("maxMinutes:  " + config.getMaxMinutes() + "\r\n");
        }
        break;
      case "uptime":
        out.print("start time:  " + new Date(startupTime) + "\r\n");
        out.print("uptime:  " + uptime() + "\r\n");
        break;
      case "stats":
        for (ResponseTimeStats.Summary s : ResponseTimeStats.global().summaries().values()) {
          out.print(s + "\r\n");
        }
        break;
      case "help":
        out.print("StressManager:\r\n"
            + "shutdown\r\nuptime\r\nstats\r\n"
            + "minusers <users>\r\nmaxusers <users>\r\n"
            + "test start <test_file>   (run one extra thread now)\r\n"
            + "test add <test_file>     (add to the rotation)\r\n"
            + "testtypes\r\n"
            + "logging <logger_name> <level>\r\n"
            + "get_property <name>\r\nset_property <name> <value>\r\nget_properties\r\n");
        break;
      case "shutdown":
        out.print("StressManager shutting down\r\n");
        requestShutdown();
        break;
      case "minusers": {
        int n = intArg(line);
        if (n >= 0) {
          minUsers = n;
          publish("StressManager.minusers", Integer.toString(minUsers));
        }
        out.print("minUsers " + minUsers + "\r\n");
        break;
      }
      case "maxusers": {
        int n = intArg(line);
        if (n > 0) {
          maxUsers = n; // the ThreadManager grows its slots on the same command
          publish("StressManager.maxusers", Integer.toString(maxUsers));
        }
        out.print("maxUsers " + maxUsers + "\r\n");
        break;
      }
      case "testtypes":
        out.print(TesterRegistry.getTestTypes() + "\r\n");
        break;
      case "test":
        handleTestCmd(line, out);
        break;
      case "logging":
        handleLoggingCmd(line, out);
        break;
      case "set_property": {
        String[] args = CommandProcessor.splitArgs(line);
        if (args.length < 3) {
          out.print("usage: set_property <name> <value>\r\n");
        } else {
          StressTestProperties.getStressTestProperties().setProperty(args[1], args[2]);
        }
        break;
      }
      case "get_property": {
        String name = CommandProcessor.arg(line, 1);
        String value = StressTestProperties.getStressTestProperties().getProperty(name);
        out.print((value == null ? "not set" : value) + "\r\n");
        break;
      }
      case "get_properties": {
        StressTestProperties props = StressTestProperties.getStressTestProperties();
        for (String name : props.getPropertyNames()) {
          out.print(name + ": " + props.getProperty(name) + "\r\n");
        }
        break;
      }
      default:
        break;
    }
  }

  private void handleTestCmd(String line, PrintWriter out) {
    String sub = CommandProcessor.arg(line, 1);
    String file = CommandProcessor.arg(line, 2);
    if (sub == null || file == null) {
      out.print("usage: test start|add <test_file>\r\n");
      return;
    }
    file = PathExpander.expand(file);
    if (!new File(file).exists()) {
      out.print("invalid filename:  " + file + "\r\n");
      return;
    }
    if (sub.equalsIgnoreCase("start")) {
      out.print("starting test " + file + "\r\n");
      threadMgr.addCmdUser(file);
    } else if (sub.equalsIgnoreCase("add")) {
      out.print("adding test " + file + "\r\n");
      addTestLocation(file);
    }
  }

  /** {@code logging <logger> <level>} - adjusts a java.util.logging logger and its handlers. */
  private void handleLoggingCmd(String line, PrintWriter out) {
    String[] args = CommandProcessor.splitArgs(line);
    if (args.length < 3) {
      out.print("usage: logging <logger_name> <OFF|SEVERE|WARNING|INFO|CONFIG|FINE|FINER|FINEST|ALL>\r\n");
      return;
    }
    Level level;
    try {
      level = Level.parse(args[2].toUpperCase());
    } catch (IllegalArgumentException e) {
      out.print("unknown level " + args[2] + "\r\n");
      return;
    }
    org.stressframework.util.Logging.setLevel(args[1], level);
    out.print("logger " + args[1] + " set to " + level + "\r\n");
    publish("StressManager.logging." + args[1], level.toString());
  }

  private static int intArg(String line) {
    String s = CommandProcessor.arg(line, 1);
    try {
      return s == null ? -1 : Integer.parseInt(s);
    } catch (NumberFormatException e) {
      return -1;
    }
  }

  private String uptime() {
    return TimeUtils.formatDuration(Duration.ofMillis(System.currentTimeMillis() - startupTime));
  }

  /** Loads a stress config file, optionally overriding its connection file, and runs it. */
  public static int run(String stressConfigFile, String connectionFileOverride) throws Exception {
    StressConfig config = StressConfig.load(stressConfigFile);
    if (connectionFileOverride != null) {
      config.setConnectLocation(PathExpander.expand(connectionFileOverride));
    }
    StressManager manager = new StressManager(config);
    manager.initialize();
    return manager.runTests();
  }
}
