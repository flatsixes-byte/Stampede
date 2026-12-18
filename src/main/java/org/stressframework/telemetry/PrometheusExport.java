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
package org.stressframework.telemetry;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The telemetry data in the Prometheus text format, served at
 * {@code /metrics} by the {@link TelemetryWatcher}, for Prometheus, or an
 * OpenTelemetry collector's Prometheus receiver, to scrape:
 *
 * <ul>
 *   <li>{@code stampede_operations_total}, {@code stampede_operation_failures_total} and
 *       {@code stampede_operations_skipped_total}, by {@code operation};</li>
 *   <li>{@code stampede_response_time_seconds}: a summary by {@code operation} with the
 *       0.5, 0.95, 0.99 and 0.999 quantiles over the run so far (after the warm-up),
 *       plus {@code stampede_response_time_max_seconds}; for paced operations
 *       {@code stampede_service_time_seconds} too;</li>
 *   <li>users ({@code stampede_users_running}, {@code stampede_users_started_total}),
 *       stalled, abandoned and recovered threads, database errors by {@code category},
 *       records written;</li>
 *   <li>the database server's own statistics ({@code stampede_db_server_*}, by
 *       {@code server}), when the adapter reads them.</li>
 * </ul>
 *
 * Counters only go up during a run; use {@code rate()} for per-second figures.
 */
public final class PrometheusExport {

  /** The content type of the text format. */
  public static final String CONTENT_TYPE = "text/plain; version=0.0.4; charset=utf-8";

  private static final String[][] QUANTILES = {
      {"p50_ms", "0.5"}, {"p90_ms", "0.9"}, {"p95_ms", "0.95"}, {"p99_ms", "0.99"}, {"p999_ms", "0.999"}};
  private static final String[][] SERVICE_QUANTILES = {{"svc_p50_ms", "0.5"}, {"svc_p99_ms", "0.99"}};

  /** {@code StressManager.<key>}: metric name, type, help. */
  private static final String[][] MANAGER = {
      {"current_running", "stampede_users_running", "gauge", "Simulated users running now."},
      {"users_started", "stampede_users_started_total", "counter", "Simulated users started in this run."},
      {"minusers", "stampede_users_min", "gauge", "The run's min-users."},
      {"maxusers", "stampede_users_max", "gauge", "The run's max-users."},
      {"stalled", "stampede_threads_stalled_total", "counter", "Operations the stall watchdog found stalled."},
      {"abandoned", "stampede_threads_abandoned_total", "counter", "Stalled threads abandoned and replaced."},
      {"recovered", "stampede_threads_recovered_total", "counter", "Abandoned threads that came back."},
      {"abandoned_now", "stampede_threads_abandoned", "gauge", "Abandoned threads still stuck."}};

  private PrometheusExport() {
  }

  /** The exposition of {@code data}, a snapshot of the telemetry keys and values. */
  public static String render(Map<String, String> data) {
    Families out = new Families();
    Map<String, Map<String, Double>> ops = new LinkedHashMap<>();
    for (Map.Entry<String, String> e : data.entrySet()) {
      String key = e.getKey();
      Double v = number(e.getValue());
      if (v == null) {
        continue;
      }
      if (key.startsWith("stats.")) {
        int dot = key.lastIndexOf('.');
        if (dot > "stats.".length()) {
          ops.computeIfAbsent(key.substring("stats.".length(), dot), k -> new LinkedHashMap<>())
              .put(key.substring(dot + 1), v);
        }
      } else if (key.startsWith("StressManager.")) {
        String name = key.substring("StressManager.".length());
        for (String[] m : MANAGER) {
          if (m[0].equals(name)) {
            out.add(m[1], m[2], m[3], "", v);
          }
        }
      } else if (key.startsWith("db.errors.")) {
        out.add("stampede_db_errors_total", "counter", "Failed database operations, by kind of error.",
            labels("category", key.substring("db.errors.".length())), v);
      } else if (key.equals("db.records.written")) {
        out.add("stampede_db_records_written_total", "counter", "Records written to the database.", "", v);
      } else if (key.startsWith("dbserver.gauge.") || key.startsWith("dbserver.counter.")) {
        boolean counter = key.startsWith("dbserver.counter.");
        String rest = key.substring(counter ? "dbserver.counter.".length() : "dbserver.gauge.".length());
        int at = rest.lastIndexOf('@');
        if (at > 0) {
          String metric = "stampede_db_server_" + sanitize(rest.substring(0, at)) + (counter ? "_total" : "");
          out.add(metric, counter ? "counter" : "gauge", "The database server's " + rest.substring(0, at)
              + (counter ? ", since the server started." : "."), labels("server", rest.substring(at + 1)), v);
        }
      }
    }
    for (Map.Entry<String, Map<String, Double>> op : ops.entrySet()) {
      Map<String, Double> m = op.getValue();
      String label = labels("operation", op.getKey());
      Double count = m.get("count");
      if (count == null) {
        continue; // not an operation's statistics
      }
      out.add("stampede_operations_total", "counter", "Operations done, by operation (after the warm-up).", label, count);
      if (m.containsKey("failures")) {
        out.add("stampede_operation_failures_total", "counter", "Operations that failed.", label, m.get("failures"));
      }
      if (m.containsKey("skipped")) {
        out.add("stampede_operations_skipped_total", "counter",
            "Scheduled starts skipped because the test fell too far behind.", label, m.get("skipped"));
      }
      String rt = "stampede_response_time_seconds";
      String rtHelp = "Response time over the run so far: from the scheduled start for paced operations.";
      for (String[] q : QUANTILES) {
        if (m.containsKey(q[0])) {
          out.add(rt, "summary", rtHelp, labels("operation", op.getKey(), "quantile", q[1]), m.get(q[0]) / 1000);
        }
      }
      if (m.containsKey("mean_ms")) {
        out.add(rt, "summary", rtHelp, label, m.get("mean_ms") * count / 1000, "_sum");
      }
      out.add(rt, "summary", rtHelp, label, count, "_count");
      if (m.containsKey("max_ms")) {
        out.add("stampede_response_time_max_seconds", "gauge", "The slowest response time so far.", label,
            m.get("max_ms") / 1000);
      }
      for (String[] q : SERVICE_QUANTILES) {
        if (m.containsKey(q[0])) {
          out.add("stampede_service_time_seconds", "gauge",
              "Service time (the operation alone) of a paced operation, by quantile.",
              labels("operation", op.getKey(), "quantile", q[1]), m.get(q[0]) / 1000);
        }
      }
    }
    return out.toString();
  }

  /** A metric name part: lower case letters, digits and underscores. */
  static String sanitize(String s) {
    String n = s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]+", "_").replaceAll("^_+|_+$", "");
    return n.isEmpty() ? "unnamed" : n;
  }

  private static String labels(String... nameValues) {
    StringBuilder sb = new StringBuilder("{");
    for (int i = 0; i < nameValues.length; i += 2) {
      sb.append(i == 0 ? "" : ",").append(nameValues[i]).append("=\"")
          .append(nameValues[i + 1].replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")).append('"');
    }
    return sb.append('}').toString();
  }

  private static Double number(String s) {
    if (s == null) {
      return null;
    }
    try {
      double d = Double.parseDouble(s.trim());
      return Double.isNaN(d) ? null : d;
    } catch (NumberFormatException e) {
      return null;
    }
  }

  /** Metric families in the order first seen, each with HELP and TYPE once. */
  private static final class Families {
    private final Map<String, List<String>> lines = new LinkedHashMap<>();
    private final Map<String, String> headers = new LinkedHashMap<>();

    void add(String name, String type, String help, String labels, double value) {
      add(name, type, help, labels, value, "");
    }

    void add(String name, String type, String help, String labels, double value, String suffix) {
      headers.computeIfAbsent(name, n -> "# HELP " + n + " " + help + "\n# TYPE " + n + " " + type + "\n");
      lines.computeIfAbsent(name, n -> new ArrayList<>()).add(name + suffix + labels + " " + format(value));
    }

    private static String format(double v) {
      if (Double.isInfinite(v)) {
        return v > 0 ? "+Inf" : "-Inf";
      }
      if (v == Math.rint(v) && Math.abs(v) < 1e15) {
        return Long.toString((long) v);
      }
      // 9 significant digits, so 0.0131 is not written 0.013099999999999999
      return new java.math.BigDecimal(v).round(new java.math.MathContext(9)).stripTrailingZeros().toPlainString();
    }

    @Override
    public String toString() {
      StringBuilder sb = new StringBuilder();
      for (Map.Entry<String, List<String>> f : lines.entrySet()) {
        sb.append(headers.get(f.getKey()));
        for (String line : f.getValue()) {
          sb.append(line).append('\n');
        }
      }
      return sb.toString();
    }
  }
}
