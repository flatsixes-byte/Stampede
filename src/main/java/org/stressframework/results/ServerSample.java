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
package org.stressframework.results;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One sample of a database server's own statistics, as an adapter reads
 * them (MongoDB: {@code serverStatus}). Names are {@code group.series}, e.g.
 * {@code connections.current} or {@code operations.reads}: the report draws
 * a chart per group, so keep a group to at most three series in one unit.
 *
 * <ul>
 *   <li>a <b>gauge</b> is a level at the time of the sample (connections open,
 *       cache in use);</li>
 *   <li>a <b>counter</b> only goes up (operations since the server started):
 *       the report and {@code /metrics} turn it into a rate per second.</li>
 * </ul>
 *
 * {@link #record} appends the sample to the run's {@code server-metrics.jsonl}
 * and keeps the latest per server for the Prometheus export.
 */
public final class ServerSample {

  private static final Map<String, ServerSample> LATEST = new ConcurrentHashMap<>();

  private final Map<String, Double> gauges = new LinkedHashMap<>();
  private final Map<String, Double> counters = new LinkedHashMap<>();

  /** Adds a gauge; a null value (a statistic this server lacks) is left out. */
  public ServerSample gauge(String name, Number value) {
    if (value != null) {
      gauges.put(name, value.doubleValue());
    }
    return this;
  }

  /** Adds a counter; a null value is left out. */
  public ServerSample counter(String name, Number value) {
    if (value != null) {
      counters.put(name, value.doubleValue());
    }
    return this;
  }

  public Map<String, Double> getGauges() {
    return Collections.unmodifiableMap(gauges);
  }

  public Map<String, Double> getCounters() {
    return Collections.unmodifiableMap(counters);
  }

  public boolean isEmpty() {
    return gauges.isEmpty() && counters.isEmpty();
  }

  /** Writes the sample to the current run, if any, and keeps it as the server's latest. */
  public static void record(String server, ServerSample sample) {
    LATEST.put(server, sample);
    RunResults run = RunResults.current();
    if (run != null) {
      run.appendServerSample(server, sample);
    }
  }

  /** The latest sample of each server, by server name. */
  public static Map<String, ServerSample> latest() {
    return Collections.unmodifiableMap(LATEST);
  }

  /** Forgets every server, e.g. between runs in one JVM. */
  public static void clear() {
    LATEST.clear();
  }

  /** {@code {"time":...,"server":...,"gauges":{...},"counters":{...}}} */
  String toJson(String time, String server) {
    StringBuilder sb = new StringBuilder("{\"time\":").append(Csv.json(time))
        .append(",\"server\":").append(Csv.json(server));
    append(sb, "gauges", gauges);
    append(sb, "counters", counters);
    return sb.append('}').toString();
  }

  private static void append(StringBuilder sb, String key, Map<String, Double> values) {
    sb.append(",\"").append(key).append("\":{");
    boolean first = true;
    for (Map.Entry<String, Double> e : values.entrySet()) {
      sb.append(first ? "" : ",").append(Csv.json(e.getKey())).append(':');
      double v = e.getValue();
      sb.append(Double.isFinite(v) ? (v == Math.rint(v) && Math.abs(v) < 1e15 ? Long.toString((long) v) : Double.toString(v)) : "null");
      first = false;
    }
    sb.append('}');
  }
}
