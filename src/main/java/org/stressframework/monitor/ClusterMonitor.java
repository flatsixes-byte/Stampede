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
package org.stressframework.monitor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;

import org.stressframework.results.ResultsLogger;
import org.stressframework.telemetry.TelemetryReader;

/**
 * Collects telemetry from the {@link HostMonitor}s on several machines and
 * periodically logs a one-line summary per host - a single view of the
 * health of a whole cluster under test.
 *
 * <pre>
 * java org.stressframework.monitor.ClusterMonitor [-interval secs] [-log file] host1[:port] host2[:port] ...
 * </pre>
 */
public class ClusterMonitor extends Thread {

  public static final long DEFAULT_INTERVAL_MILLIS = 60_000L;

  /** Stats shown in the per-host summary line, in order. */
  private static final String[] SUMMARY_KEYS = {
      "process.pid", "process.resident_kb", "process.cpu_time_secs",
      "host.cpu_percent", "host.load_average", "host.free_memory", "host.used_swap",
      "monitor.last_updated"};

  private final List<TelemetryReader> readers = new ArrayList<>();
  /** source (host:port) -> key -> value */
  private final Map<String, Map<String, String>> data = new ConcurrentHashMap<>();
  private volatile boolean shutdownRequested = false;
  private long intervalMillis = DEFAULT_INTERVAL_MILLIS;
  private ResultsLogger logger;

  public ClusterMonitor() {
    super("ClusterMonitor");
  }

  public void setIntervalMillis(long millis) {
    this.intervalMillis = millis;
  }

  public void setLogFile(String file) {
    logger = file == null ? null : new ResultsLogger(file);
    if (logger != null) {
      logger.init();
    }
  }

  /** Starts following a host monitor. Reconnects automatically if it restarts. */
  public void addHost(String host, int port) {
    String source = host + ":" + port;
    Map<String, String> values = new ConcurrentSkipListMap<>();
    data.put(source, values);
    TelemetryReader reader = new TelemetryReader(host, port);
    reader.setReconnectIntervalMillis(10_000L);
    reader.addTelemetryObserver(values::put);
    reader.start();
    readers.add(reader);
  }

  /** Latest values seen from each source, keyed by host:port. */
  public Map<String, Map<String, String>> snapshot() {
    Map<String, Map<String, String>> copy = new TreeMap<>();
    data.forEach((k, v) -> copy.put(k, new TreeMap<>(v)));
    return copy;
  }

  public void shutdown() {
    shutdownRequested = true;
    for (TelemetryReader r : readers) {
      r.shutdown();
    }
    interrupt();
  }

  protected void logOutput() {
    for (Map.Entry<String, Map<String, String>> e : snapshot().entrySet()) {
      StringBuilder sb = new StringBuilder("host ").append(e.getKey());
      for (String suffix : SUMMARY_KEYS) {
        sb.append(' ').append(suffix).append(": ").append(findBySuffix(e.getValue(), "." + suffix));
      }
      String line = sb.toString();
      System.out.println(line);
      if (logger != null) {
        logger.logMessage(line);
      }
    }
  }

  private static String findBySuffix(Map<String, String> values, String suffix) {
    for (Map.Entry<String, String> e : values.entrySet()) {
      if (e.getKey().endsWith(suffix)) {
        return e.getValue();
      }
    }
    return "-";
  }

  @Override
  public void run() {
    while (!shutdownRequested) {
      try {
        Thread.sleep(intervalMillis);
        logOutput();
      } catch (InterruptedException e) {
        break;
      }
    }
  }

  public static void main(String[] args) throws InterruptedException {
    ClusterMonitor monitor = new ClusterMonitor();
    for (int i = 0; i < args.length; i++) {
      if (args[i].equals("-interval")) {
        monitor.setIntervalMillis(Long.parseLong(args[++i]) * 1000L);
      } else if (args[i].equals("-log")) {
        monitor.setLogFile(args[++i]);
      } else {
        String[] hp = args[i].split(":");
        int port = hp.length > 1 ? Integer.parseInt(hp[1]) : HostMonitor.DEFAULT_TELEMETRY_PORT;
        monitor.addHost(hp[0], port);
      }
    }
    if (monitor.readers.isEmpty()) {
      monitor.addHost("localhost", HostMonitor.DEFAULT_TELEMETRY_PORT);
    }
    monitor.start();
    monitor.join();
  }
}
