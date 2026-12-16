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

import java.io.IOException;
import java.net.InetAddress;
import java.util.Map;
import java.util.Optional;

import org.stressframework.results.ResultsLogger;
import org.stressframework.telemetry.TelemetryServer;
import org.stressframework.util.TimeUtils;

/**
 * Runs on a machine hosting the system under test and publishes its health
 * as telemetry, while logging it to a file.
 *
 * <p>Telemetry keys are {@code <host>.host.<stat>} (CPU, load, memory,
 * swap) and, when a target process is configured,
 * {@code <host>.process.<stat>} (pid, memory, CPU time). A change of the
 * target's PID - i.e. it crashed and restarted - is logged as {@code RESTART}.
 *
 * <pre>
 * java org.stressframework.monitor.HostMonitor [-port 33449] [-process name | -pid n]
 *      [-interval secs] [-log HostMonitor.log]
 * </pre>
 * Point a {@link ClusterMonitor} or {@code TelemetryWatcher} at the port.
 */
public class HostMonitor extends Thread {

  public static final int DEFAULT_TELEMETRY_PORT = 33449;
  public static final long DEFAULT_MONITOR_INTERVAL_MILLIS = 30_000L;
  public static final String DEFAULT_RESULTS_LOG_FILE = "HostMonitor.log";

  private final int telemetryPort;
  private String processName;
  private long targetPid = -1;
  private long monitorIntervalMillis = DEFAULT_MONITOR_INTERVAL_MILLIS;
  private String logFile = DEFAULT_RESULTS_LOG_FILE;
  private String hostName = "localhost";
  private volatile boolean shutdownRequested = false;
  private TelemetryServer telemetryServer;
  private ResultsLogger logger;
  private long lastPid = -1;

  public HostMonitor() {
    this(DEFAULT_TELEMETRY_PORT);
  }

  public HostMonitor(int telemetryPort) {
    super("HostMonitor");
    this.telemetryPort = telemetryPort;
  }

  public void setProcessName(String processName) {
    this.processName = processName;
  }

  public void setTargetPid(long pid) {
    this.targetPid = pid;
  }

  public void setMonitorIntervalMillis(long millis) {
    this.monitorIntervalMillis = millis;
  }

  public void setLogFile(String logFile) {
    this.logFile = logFile;
  }

  public TelemetryServer getTelemetryServer() {
    return telemetryServer;
  }

  public void initialize() throws IOException {
    try {
      hostName = InetAddress.getLocalHost().getHostName();
    } catch (IOException e) {
      hostName = "localhost";
    }
    telemetryServer = new TelemetryServer(telemetryPort);
    telemetryServer.start();
    if (logFile != null) {
      logger = new ResultsLogger(logFile);
      logger.init();
    }
  }

  public void shutdown() {
    shutdownRequested = true;
    interrupt();
    if (telemetryServer != null) {
      telemetryServer.shutdown();
    }
    if (logger != null) {
      logger.close();
    }
  }

  /** Takes one sample, publishes and logs it. */
  public void doMonitor() {
    HostStats host = HostStats.sample();
    publish("host", host.toMap());
    log(hostName + ": " + host);

    Optional<ProcessStats> proc = Optional.empty();
    if (targetPid > 0) {
      proc = ProcessStats.sampleByPid(targetPid);
    } else if (processName != null) {
      proc = ProcessStats.sampleByName(processName);
    }

    if (proc.isPresent()) {
      ProcessStats p = proc.get();
      publish("process", p.toMap());
      log(hostName + ": " + (processName != null ? processName + " " : "") + p);
      if (lastPid != -1 && p.pid != lastPid) {
        log("RESTART:  " + hostName + " PID change:  " + lastPid + " changed to " + p.pid);
      }
      lastPid = p.pid;
    } else if (processName != null || targetPid > 0) {
      telemetryServer.sendTelemetry(hostName + ".process.pid", "not running");
      log(hostName + ": target process " + (processName != null ? processName : targetPid) + " NOT RUNNING");
    }

    telemetryServer.sendTelemetry(hostName + ".monitor.last_updated",
        TimeUtils.isoTimestamp(System.currentTimeMillis()));
  }

  private void publish(String group, Map<String, String> values) {
    for (Map.Entry<String, String> e : values.entrySet()) {
      telemetryServer.sendTelemetry(hostName + "." + group + "." + e.getKey(), e.getValue());
    }
  }

  private void log(String msg) {
    if (logger != null) {
      logger.logMessage(msg);
    } else {
      System.out.println(msg);
    }
  }

  @Override
  public void run() {
    while (!shutdownRequested) {
      try {
        doMonitor();
        Thread.sleep(monitorIntervalMillis);
      } catch (InterruptedException e) {
        break;
      } catch (RuntimeException e) {
        e.printStackTrace();
      }
    }
  }

  public static void main(String[] args) throws Exception {
    int port = DEFAULT_TELEMETRY_PORT;
    String process = null;
    long pid = -1;
    long interval = DEFAULT_MONITOR_INTERVAL_MILLIS;
    String log = DEFAULT_RESULTS_LOG_FILE;
    for (int i = 0; i < args.length; i++) {
      switch (args[i]) {
        case "-port": port = Integer.parseInt(args[++i]); break;
        case "-process": process = args[++i]; break;
        case "-pid": pid = Long.parseLong(args[++i]); break;
        case "-interval": interval = Long.parseLong(args[++i]) * 1000L; break;
        case "-log": log = args[++i]; break;
        default:
          System.err.println("usage: HostMonitor [-port n] [-process name | -pid n] [-interval secs] [-log file]");
          System.exit(1);
      }
    }
    HostMonitor monitor = new HostMonitor(port);
    monitor.setProcessName(process);
    monitor.setTargetPid(pid);
    monitor.setMonitorIntervalMillis(interval);
    monitor.setLogFile(log);
    monitor.initialize();
    monitor.start();
    monitor.join();
  }
}
