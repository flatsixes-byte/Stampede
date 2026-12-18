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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.stressframework.core.StressContext;
import org.stressframework.results.Csv;
import org.stressframework.results.RunResults;
import org.stressframework.results.ServerSample;

/**
 * Samples a database server's own statistics through a run
 * ({@link DatabaseAdapter#serverMetrics()}), on a thread and an adapter of
 * its own: one per server (adapter and connection settings), started when the
 * run's first connection to it opens and stopped when the run closes. Adds a
 * {@code server_metrics} section to the run's summary.
 */
final class ServerMetricsPoller implements Runnable {

  private static final Map<String, ServerMetricsPoller> POLLERS = new HashMap<>();

  private final String adapterName;
  private final DatabaseConnectionInfo info;
  private final RunResults run;
  private final long intervalNanos;
  private final String server;
  private final Thread thread;
  private volatile boolean stopping;
  private volatile long samples;
  private volatile String note;

  private ServerMetricsPoller(String adapterName, DatabaseConnectionInfo info, RunResults run, double seconds) {
    this.adapterName = adapterName;
    this.info = info;
    this.run = run;
    this.intervalNanos = (long) (seconds * 1e9);
    this.server = serverName(info);
    this.thread = new Thread(this, "server-metrics " + server);
    thread.setDaemon(true);
  }

  /** Starts sampling the server {@code info} names, unless already sampled in this run, or no run is in progress. */
  static void ensureStarted(String adapterName, DatabaseConnectionInfo info) {
    RunResults run = RunResults.current();
    double seconds = StressContext.getServerMetricsSeconds();
    if (run == null || seconds <= 0) {
      return;
    }
    String key = adapterName.toLowerCase() + "|" + info.sharingKey();
    synchronized (POLLERS) {
      ServerMetricsPoller p = POLLERS.get(key);
      if (p != null && p.run == run) {
        return;
      }
      ServerMetricsPoller poller = new ServerMetricsPoller(adapterName, info, run, seconds);
      POLLERS.put(key, poller);
      run.addCloseHook(poller::stop);
      poller.thread.start();
    }
  }

  @Override
  public void run() {
    DatabaseAdapter adapter = null;
    try {
      adapter = DatabaseAdapterRegistry.newAdapter(adapterName);
      adapter.open(info);
      long next = System.nanoTime();
      while (!stopping) {
        ServerSample sample = adapter.serverMetrics();
        if (sample == null) {
          return; // this adapter reads none
        }
        if (!sample.isEmpty()) {
          ServerSample.record(server, sample);
          publish(sample);
          samples++;
        }
        next += intervalNanos;
        long wait = next - System.nanoTime();
        if (wait > 0) {
          TimeUnit.NANOSECONDS.sleep(wait);
        } else {
          next = System.nanoTime(); // a slow sample: no catching up
        }
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (Exception e) {
      if (!stopping) {
        note = "cannot read the server's statistics: " + firstLine(e);
        System.out.println("server metrics for " + server + ": " + note + " (the run carries on without them)");
      }
    } finally {
      if (adapter != null) {
        try {
          adapter.close();
        } catch (Exception ignored) {
          // closing a client we only read from
        }
      }
    }
  }

  /**
   * As telemetry, for the watcher's pages and {@code /metrics}:
   * {@code dbserver.gauge.<name>@<server>} and {@code dbserver.counter.<name>@<server>}.
   */
  private void publish(ServerSample sample) {
    for (Map.Entry<String, Double> e : sample.getGauges().entrySet()) {
      StressContext.sendTelemetry("dbserver.gauge." + e.getKey() + "@" + server, number(e.getValue()));
    }
    for (Map.Entry<String, Double> e : sample.getCounters().entrySet()) {
      StressContext.sendTelemetry("dbserver.counter." + e.getKey() + "@" + server, number(e.getValue()));
    }
  }

  private static String number(double v) {
    return v == Math.rint(v) && Math.abs(v) < 1e15 ? Long.toString((long) v) : String.format(java.util.Locale.ROOT, "%.3f", v);
  }

  /** Stops sampling and updates the summary's server_metrics section. */
  private void stop() {
    stopping = true;
    thread.interrupt();
    try {
      thread.join(5_000);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
    List<ServerMetricsPoller> mine = new ArrayList<>();
    synchronized (POLLERS) {
      for (ServerMetricsPoller p : POLLERS.values()) {
        if (p.run == run) {
          mine.add(p);
        }
      }
    }
    StringBuilder sb = new StringBuilder("[");
    for (ServerMetricsPoller p : mine) {
      if (p.samples == 0 && p.note == null) {
        continue; // an adapter that reads none
      }
      sb.append(sb.length() > 1 ? ", " : "").append("{\"server\": ").append(Csv.json(p.server))
          .append(", \"adapter\": ").append(Csv.json(p.adapterName))
          .append(", \"interval_sec\": ").append(p.intervalNanos / 1e9)
          .append(", \"samples\": ").append(p.samples)
          .append(", \"note\": ").append(p.note == null ? "null" : Csv.json(p.note)).append('}');
    }
    if (sb.length() > 1) {
      run.putSummarySection("server_metrics", sb.append(']').toString());
    }
  }

  /** The hosts, or the URI without its scheme, credentials, database and options. */
  static String serverName(DatabaseConnectionInfo info) {
    if (info.getUri() == null) {
      return info.getHosts().isEmpty() ? "(no hosts)" : String.join(",", info.getHosts());
    }
    String s = info.getUri().replaceFirst("^[A-Za-z0-9+.-]+://", "");
    s = s.substring(s.lastIndexOf('@', indexOfAny(s, "/?")) + 1);
    int end = indexOfAny(s, "/?");
    return s.substring(0, end);
  }

  private static int indexOfAny(String s, String chars) {
    for (int i = 0; i < s.length(); i++) {
      if (chars.indexOf(s.charAt(i)) >= 0) {
        return i;
      }
    }
    return s.length();
  }

  private static String firstLine(Throwable t) {
    String m = t.getMessage() == null ? t.toString() : t.getMessage();
    int nl = m.indexOf('\n');
    return nl < 0 ? m : m.substring(0, nl);
  }
}
