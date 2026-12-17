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

import java.util.ArrayList;
import java.util.List;

import org.stressframework.config.StressTestProperties;
import org.stressframework.connection.ConnectionDataManager;
import org.stressframework.results.ResponseTimeStats;
import org.stressframework.results.ResultsLoggers;
import org.stressframework.results.RunResults;
import org.stressframework.util.PathExpander;

/**
 * Command line entry point.
 *
 * <pre>
 * java -jar stampede.jar -s stressConfig.xml [-c connectInfo.xml] [-props props.xml]
 * java -jar stampede.jar -t test1.xml test2.xml ... [-c connectInfo.xml] [-l loops]
 * java -jar stampede.jar -list
 * </pre>
 *
 * {@code -s} runs a managed stress test (min/max users, control ports,
 * telemetry...). {@code -t} simply runs each test file once on its own
 * thread, without the manager - handy while developing a tester.
 */
public final class StressTestMain {

  private StressTestMain() {
  }

  public static void main(String[] args) {
    org.stressframework.util.Logging.configure();
    System.exit(run(args));
  }

  public static int run(String[] args) {
    List<String> testFiles = new ArrayList<>();
    String connectionFile = null;
    String stressConfigFile = null;
    String propertiesFile = null;
    int loops = 1;
    boolean list = false;

    try {
      for (int i = 0; i < args.length; i++) {
        switch (args[i]) {
          case "-t":
            while (i + 1 < args.length && !args[i + 1].startsWith("-")) {
              testFiles.add(PathExpander.expand(args[++i]));
            }
            break;
          case "-c": connectionFile = args[++i]; break;
          case "-s": stressConfigFile = args[++i]; break;
          case "-props": propertiesFile = args[++i]; break;
          case "-l": loops = Integer.parseInt(args[++i]); break;
          case "-list": list = true; break;
          case "-compare":
            return org.stressframework.results.RunCompare.main(
                java.util.Arrays.asList(args).subList(i + 1, args.length), System.out);
          case "-report":
            return org.stressframework.results.RunReport.main(
                java.util.Arrays.asList(args).subList(i + 1, args.length), System.out);
          case "-h":
          case "-help":
          case "--help":
            usage();
            return 0;
          default:
            System.out.println("unknown option: " + args[i]);
            usage();
            return 2;
        }
      }
    } catch (ArrayIndexOutOfBoundsException | NumberFormatException e) {
      System.out.println("bad arguments: " + e.getMessage());
      usage();
      return 2;
    }

    try {
      StressTestProperties.getStressTestProperties().initialize(propertiesFile);
      TesterRegistry.initialize();

      if (list) {
        System.out.println("Registered test types: " + TesterRegistry.getTestTypes());
        return 0;
      }
      if (stressConfigFile != null) {
        return StressManager.run(PathExpander.expand(stressConfigFile), connectionFile);
      }
      if (!testFiles.isEmpty()) {
        return runTestFiles(testFiles, connectionFile, loops);
      }
      System.out.println("Error: no stress config (-s) or test files (-t) given.");
      usage();
      return 2;
    } catch (Exception e) {
      e.printStackTrace();
      return 1;
    }
  }

  /** Runs each file once on its own thread and waits for all of them. */
  static int runTestFiles(List<String> files, String connectionFile, int loops) throws Exception {
    if (connectionFile != null) {
      ConnectionDataManager.initialize(connectionFile);
    }
    ResponseTimeStats.global().reset();
    RunResults run = RunResults.start(RunResults.defaultResultsDir(),
        "tests-" + new java.io.File(files.get(0)).getName(), true);
    ResultsLoggers.setDefaultLogFile(run.getDir().resolve("results.log").toString());
    run.putInfo("test_files", String.join(" ", files));
    run.putInfo("java", System.getProperty("java.version"));
    StallWatchdog watchdog = StressContext.getStallWatchdog();
    run.setExtraSummary(() -> {
      java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
      m.put("stalled", Long.toString(watchdog.getStalledCount()));
      m.put("abandoned", Long.toString(watchdog.getAbandonedCount()));
      m.put("recovered", Long.toString(watchdog.getRecoveredCount()));
      return m;
    });
    System.out.println("results for this run: " + run.getDir().toAbsolutePath());
    List<TestRunner> runners = new ArrayList<>();
    for (int i = 0; i < files.size(); i++) {
      TestRunner runner = new TestRunner(files.get(i), i, loops);
      System.out.println("Thread #" + i + ": starting " + files.get(i));
      runner.start();
      runners.add(runner);
    }
    int failures = 0;
    for (TestRunner runner : runners) {
      runner.awaitDone(0);
      if (runner.getFailure() != null || runner.isAbandoned()) {
        failures++;
      }
    }
    for (ResponseTimeStats.Summary s : ResponseTimeStats.global().summaries().values()) {
      System.out.println("STATS " + s);
    }
    System.out.println("results for this run: " + run.getDir().toAbsolutePath());
    run.close();
    ResultsLoggers.closeAll();
    return failures == 0 ? 0 : 1;
  }

  private static void usage() {
    System.out.println("Usage: java " + StressTestMain.class.getName() + " (options)");
    System.out.println("options:");
    System.out.println("  -s stressConfig.xml        run a managed stress test");
    System.out.println("  -t test.xml ...            run individual test files once each");
    System.out.println("  -c connectInfo.xml         connection file (overrides the stress config's)");
    System.out.println("  -props properties.xml      framework properties (e.g. stress.extension.N)");
    System.out.println("  -l numberOfLoops           repeat -t tests (default 1)");
    System.out.println("  -list                      list registered test types");
    System.out.println("  -compare [runA] runB       compare two run folders (or runB with the previous run");
    System.out.println("                             of the same config); exit code 3 on a regression;");
    System.out.println("                             options -threshold pct (default 10), -min-ms ms (0.5)");
    System.out.println("  -report runFolder ...      rebuild report.html for a run folder");
    System.out.println("  -h                         print this help");
  }
}
