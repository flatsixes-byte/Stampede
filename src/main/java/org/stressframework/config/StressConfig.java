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
package org.stressframework.config;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

import org.stressframework.command.CommandProcessor;
import org.stressframework.core.StallWatchdog;
import org.stressframework.results.Slo;
import org.stressframework.telemetry.TelemetryServer;
import org.stressframework.telemetry.TelemetryWatcher;
import org.stressframework.util.PathExpander;
import org.stressframework.util.XmlUtils;

/**
 * The stress configuration file - the "how" of a run: how many concurrent
 * users, for how long, which test files to cycle through, and which control
 * ports to open.
 *
 * <pre>
 * &lt;stress-config&gt;
 *   &lt;connect-location&gt;${STRESS_HOME}/config/connectInfo.xml&lt;/connect-location&gt;
 *   &lt;min-users&gt;5&lt;/min-users&gt;          &lt;!-- refill to max when running drops to this --&gt;
 *   &lt;max-users&gt;25&lt;/max-users&gt;         &lt;!-- concurrent test threads --&gt;
 *   &lt;total-users&gt;1000&lt;/total-users&gt;   &lt;!-- optional: stop after starting this many --&gt;
 *   &lt;max-minutes&gt;60&lt;/max-minutes&gt;     &lt;!-- optional: stop after this long --&gt;
 *   &lt;results-logfile&gt;results.log&lt;/results-logfile&gt;
 *   &lt;telemetry-port&gt;26667&lt;/telemetry-port&gt;  &lt;!-- -1 disables, 0 = any free port --&gt;
 *   &lt;cmd-port&gt;26666&lt;/cmd-port&gt;
 *   &lt;cmd-bind-address&gt;127.0.0.1&lt;/cmd-bind-address&gt;
 *   &lt;watcher-port&gt;26669&lt;/watcher-port&gt;
 *   &lt;output-interval&gt;240&lt;/output-interval&gt;  &lt;!-- secs between thread state dumps --&gt;
 *   &lt;poll-interval&gt;15&lt;/poll-interval&gt;      &lt;!-- secs between manager checks --&gt;
 *   &lt;stats-interval&gt;60&lt;/stats-interval&gt;    &lt;!-- secs between perf summaries --&gt;
 *   &lt;validation-threads&gt;2&lt;/validation-threads&gt;
 *   &lt;max-time&gt;60&lt;/max-time&gt;         &lt;!-- secs before an operation counts as stalled
 *                                       (default 60, 0 = off); a test's &lt;maxtime&gt; overrides it --&gt;
 *   &lt;abandon-after&gt;30&lt;/abandon-after&gt; &lt;!-- secs a stalled thread gets before it is replaced --&gt;
 *   &lt;max-abandoned&gt;10&lt;/max-abandoned&gt; &lt;!-- optional cap on stuck abandoned threads --&gt;
 *   &lt;results-dir&gt;${STRESS_HOME}/results&lt;/results-dir&gt;  &lt;!-- a folder per run is made here --&gt;
 *   &lt;operations-log&gt;true&lt;/operations-log&gt;  &lt;!-- every operation to operations.csv.gz --&gt;
 *   &lt;warm-up&gt;60&lt;/warm-up&gt;              &lt;!-- seconds left out of the statistics --&gt;
 *   &lt;server-metrics&gt;5&lt;/server-metrics&gt;  &lt;!-- seconds between samples of the database server's own statistics; 0: none --&gt;
 *   &lt;slos&gt;                              &lt;!-- pass/fail limits checked at the end (exit code 3) --&gt;
 *     &lt;slo operation="mongo-mix" p99-ms="10" error-rate="0.1%"/&gt;
 *   &lt;/slos&gt;
 *   &lt;stress-tests&gt;
 *     &lt;test-location&gt;tests/load.xml&lt;/test-location&gt;
 *   &lt;/stress-tests&gt;
 *   &lt;schedule-tests&gt;
 *     &lt;test-location&gt;tests/nightly-check.xml&lt;/test-location&gt;
 *   &lt;/schedule-tests&gt;
 * &lt;/stress-config&gt;
 * </pre>
 */
public class StressConfig {

  public static final int DISABLED = -1;

  private String connectLocation;
  private int minUsers = 0;
  private int maxUsers = 1;
  private int totalUsers = Integer.MAX_VALUE;
  private int maxMinutes = Integer.MAX_VALUE;
  private final List<String> setupLocations = new ArrayList<>();
  private final List<String> testLocations = new ArrayList<>();
  private final List<String> scheduleLocations = new ArrayList<>();
  private String resultsLogfile;
  private int telemetryPort = TelemetryServer.DEFAULT_PORT;
  private int cmdPort = CommandProcessor.DEFAULT_PORT;
  private String cmdBindAddress = "127.0.0.1";
  private int watcherPort = TelemetryWatcher.DEFAULT_PORT;
  private int outputIntervalSeconds = 0;
  private long pollIntervalMillis = 15_000L;
  private long statsIntervalMillis = 60_000L;
  private int validationThreads = 1;
  private long maxTimeMillis = StallWatchdog.DEFAULT_MAX_MILLIS;
  private long abandonAfterMillis = 30_000L;
  private int maxAbandoned = 0;
  private String sourceFile;
  private String resultsDir;
  private boolean operationsLog = true;
  private long warmUpSeconds;
  private double serverMetricsSeconds = 5;
  private final List<Slo> slos = new ArrayList<>();

  public StressConfig() {
  }

  public static StressConfig load(String fileName) throws IOException {
    StressConfig config = new StressConfig();
    config.sourceFile = PathExpander.expand(fileName);
    Document doc = XmlUtils.parse(config.sourceFile);
    for (Element e : XmlUtils.childElements(doc.getDocumentElement())) {
      config.apply(e);
    }
    return config;
  }

  private void apply(Element e) {
    String text = XmlUtils.getText(e);
    switch (e.getTagName().toLowerCase()) {
      case "connect-location": connectLocation = PathExpander.expand(text); break;
      case "min-users": minUsers = XmlUtils.parseInt(text, minUsers); break;
      case "max-users": maxUsers = XmlUtils.parseInt(text, maxUsers); break;
      case "total-users": totalUsers = XmlUtils.parseInt(text, totalUsers); break;
      case "max-minutes": maxMinutes = XmlUtils.parseInt(text, maxMinutes); break;
      case "setup-locations": readLocations(e, "setup-location", setupLocations); break;
      case "stress-tests": readLocations(e, "test-location", testLocations); break;
      case "schedule-tests": readLocations(e, "test-location", scheduleLocations); break;
      case "results-logfile": resultsLogfile = PathExpander.expand(text); break;
      case "telemetry-port": telemetryPort = XmlUtils.parseInt(text, telemetryPort); break;
      case "cmd-port": cmdPort = XmlUtils.parseInt(text, cmdPort); break;
      case "cmd-bind-address": cmdBindAddress = XmlUtils.isBlank(text) ? null : text; break;
      case "watcher-port": watcherPort = XmlUtils.parseInt(text, watcherPort); break;
      case "output-interval": outputIntervalSeconds = XmlUtils.parseInt(text, 0); break;
      case "poll-interval": pollIntervalMillis = 1000L * XmlUtils.parseInt(text, 15); break;
      case "stats-interval": statsIntervalMillis = 1000L * XmlUtils.parseInt(text, 60); break;
      case "validation-threads": validationThreads = XmlUtils.parseInt(text, 1); break;
      case "max-time": maxTimeMillis = secondsToMillis(text, maxTimeMillis); break;
      case "abandon-after": abandonAfterMillis = secondsToMillis(text, abandonAfterMillis); break;
      case "max-abandoned": maxAbandoned = XmlUtils.parseInt(text, 0); break;
      case "results-dir": resultsDir = XmlUtils.isBlank(text) ? null : PathExpander.expand(text); break;
      case "operations-log": operationsLog = XmlUtils.parseBoolean(text, true); break;
      case "warm-up": warmUpSeconds = XmlUtils.parseLong(text, 0); break;
      case "server-metrics": serverMetricsSeconds = Double.parseDouble(text.trim()); break;
      case "slos":
        for (Element slo : XmlUtils.childElements(e)) {
          slos.add(Slo.fromElement(slo));
        }
        break;
      default:
        System.out.println("StressConfig: ignoring unknown element <" + e.getTagName() + ">");
    }
  }

  private static void readLocations(Element parent, String tag, List<String> into) {
    for (Element loc : XmlUtils.childElements(parent, tag)) {
      String path = XmlUtils.getText(loc);
      if (!XmlUtils.isBlank(path)) {
        into.add(PathExpander.expand(path));
      }
    }
  }

  // ------------------------------------------------------------ accessors

  public String getConnectLocation() { return connectLocation; }
  public void setConnectLocation(String v) { connectLocation = v; }

  public int getMinUsers() { return minUsers; }
  public void setMinUsers(int v) { minUsers = v; }

  public int getMaxUsers() { return maxUsers; }
  public void setMaxUsers(int v) { maxUsers = v; }

  public int getTotalUsers() { return totalUsers; }
  public void setTotalUsers(int v) { totalUsers = v; }

  public int getMaxMinutes() { return maxMinutes; }
  public void setMaxMinutes(int v) { maxMinutes = v; }

  public List<String> getSetupLocations() { return setupLocations; }
  public List<String> getTestLocations() { return testLocations; }
  public List<String> getScheduleLocations() { return scheduleLocations; }

  public String getResultsLogfile() { return resultsLogfile; }
  public void setResultsLogfile(String v) { resultsLogfile = v; }

  public int getTelemetryPort() { return telemetryPort; }
  public void setTelemetryPort(int v) { telemetryPort = v; }

  public int getCmdPort() { return cmdPort; }
  public void setCmdPort(int v) { cmdPort = v; }

  public String getCmdBindAddress() { return cmdBindAddress; }
  public void setCmdBindAddress(String v) { cmdBindAddress = v; }

  public int getWatcherPort() { return watcherPort; }
  public void setWatcherPort(int v) { watcherPort = v; }

  public int getOutputIntervalSeconds() { return outputIntervalSeconds; }
  public void setOutputIntervalSeconds(int v) { outputIntervalSeconds = v; }

  public long getPollIntervalMillis() { return pollIntervalMillis; }
  public void setPollIntervalMillis(long v) { pollIntervalMillis = v; }

  public long getStatsIntervalMillis() { return statsIntervalMillis; }
  public void setStatsIntervalMillis(long v) { statsIntervalMillis = v; }

  public int getValidationThreads() { return validationThreads; }
  public void setValidationThreads(int v) { validationThreads = v; }

  /** Default stall limit for operations, in ms: 60 s unless set; 0 turns stall detection off. */
  public long getMaxTimeMillis() { return maxTimeMillis; }
  public void setMaxTimeMillis(long v) { maxTimeMillis = v; }

  /** How long a stalled thread gets to return before it is abandoned, in ms. */
  public long getAbandonAfterMillis() { return abandonAfterMillis; }
  public void setAbandonAfterMillis(long v) { abandonAfterMillis = v; }

  /** Pass/fail limits checked at the end of the run ({@code <slos>}). */
  public List<Slo> getSlos() { return slos; }

  /**
   * Seconds at the start of the load whose operations are left out of the
   * statistics, SLOs and summary (they are still in operations.csv.gz).
   * 0 (default) for none.
   */
  public long getWarmUpSeconds() { return warmUpSeconds; }
  public void setWarmUpSeconds(long s) { warmUpSeconds = s; }
  /** Seconds between samples of the database server's own statistics; 0 for none. */
  public double getServerMetricsSeconds() { return serverMetricsSeconds; }
  public void setServerMetricsSeconds(double s) { serverMetricsSeconds = s; }

  /** The file this config was loaded from, or null. */
  public String getSourceFile() { return sourceFile; }

  /** Where run folders are created; null means $STRESS_HOME/results (or ./results). */
  public String getResultsDir() { return resultsDir; }
  public void setResultsDir(String v) { resultsDir = v; }

  /** Whether every operation is written to the run's operations.csv.gz (default true). */
  public boolean isOperationsLog() { return operationsLog; }
  public void setOperationsLog(boolean v) { operationsLog = v; }

  /** Most abandoned threads allowed to be stuck at once; 0 means no limit. */
  public int getMaxAbandoned() { return maxAbandoned; }
  public void setMaxAbandoned(int v) { maxAbandoned = v; }

  private static long secondsToMillis(String text, long defaultMillis) {
    return XmlUtils.isBlank(text) ? defaultMillis : Math.round(Double.parseDouble(text.trim()) * 1000);
  }
}
