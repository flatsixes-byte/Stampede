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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import org.w3c.dom.Attr;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;

/**
 * A pass/fail limit on an operation's results, checked at the end of a run.
 *
 * <pre>
 * &lt;slos&gt;
 *   &lt;slo operation="mongo-mix" p99-ms="10" error-rate="0.1%"/&gt;
 *   &lt;slo operation="mongo-crud.*" p99.9-ms="50" min-throughput="100"/&gt;
 * &lt;/slos&gt;
 * </pre>
 *
 * <p>{@code operation} is an operation name, or a pattern where {@code *}
 * matches anything ({@code mongo-crud.*} is every CRUD step). Limits:
 * {@code p50-ms}, {@code p90-ms}, {@code p95-ms}, {@code p99-ms},
 * {@code p99.9-ms}, {@code max-ms}, {@code mean-ms} (at most, in ms; response
 * times for rate-paced operations), {@code error-rate} (at most:
 * {@code 0.1%} or {@code 0.001}), {@code max-failures} (at most) and
 * {@code min-throughput} (at least, operations per second).
 *
 * <p>An SLO whose pattern matches no operation fails, so a misspelt name
 * cannot pass unnoticed.
 */
public final class Slo {

  /** A limit and whether the operation's figure must stay below (true) or above it. */
  private static final class Limit {
    final String metric;
    final double value;
    final String text;
    final boolean atMost;

    Limit(String metric, double value, String text, boolean atMost) {
      this.metric = metric;
      this.value = value;
      this.text = text;
      this.atMost = atMost;
    }
  }

  private final String operation;
  private final Pattern pattern;
  private final List<Limit> limits = new ArrayList<>();

  public Slo(String operation) {
    if (operation == null || operation.trim().isEmpty()) {
      throw new IllegalArgumentException("an <slo> needs an operation attribute");
    }
    this.operation = operation.trim();
    // a glob: * matches anything, everything else literally
    StringBuilder re = new StringBuilder();
    String[] parts = this.operation.split("\\*", -1);
    for (int i = 0; i < parts.length; i++) {
      if (i > 0) {
        re.append(".*");
      }
      re.append(Pattern.quote(parts[i]));
    }
    this.pattern = Pattern.compile(re.toString());
  }

  /** Reads an {@code <slo>} element. */
  public static Slo fromElement(Element e) {
    Slo slo = new Slo(e.getAttribute("operation"));
    NamedNodeMap attrs = e.getAttributes();
    for (int i = 0; i < attrs.getLength(); i++) {
      Attr a = (Attr) attrs.item(i);
      if (!"operation".equals(a.getName())) {
        slo.limit(a.getName(), a.getValue());
      }
    }
    if (slo.limits.isEmpty()) {
      throw new IllegalArgumentException("<slo operation=\"" + slo.operation + "\"> sets no limits");
    }
    return slo;
  }

  /** Adds a limit, e.g. {@code limit("p99-ms", "10")} or {@code limit("error-rate", "0.1%")}. */
  public Slo limit(String metric, String value) {
    String m = metric.trim().toLowerCase(Locale.ROOT);
    String v = value.trim();
    switch (m) {
      case "p50-ms": case "p90-ms": case "p95-ms": case "p99-ms": case "p99.9-ms": case "p999-ms":
      case "max-ms": case "mean-ms":
        limits.add(new Limit(m.equals("p999-ms") ? "p99.9-ms" : m, Double.parseDouble(v), v + " ms", true));
        break;
      case "error-rate": {
        double rate = v.endsWith("%") ? Double.parseDouble(v.substring(0, v.length() - 1)) / 100.0
            : Double.parseDouble(v);
        limits.add(new Limit(m, rate, percent(rate), true));
        break;
      }
      case "max-failures":
        limits.add(new Limit(m, Double.parseDouble(v), v, true));
        break;
      case "min-throughput":
        limits.add(new Limit(m, Double.parseDouble(v), v + "/s", false));
        break;
      default:
        throw new IllegalArgumentException("unknown SLO limit " + metric + " (expected p50-ms, p90-ms, p95-ms,"
            + " p99-ms, p99.9-ms, max-ms, mean-ms, error-rate, max-failures or min-throughput)");
    }
    return this;
  }

  public String getOperation() {
    return operation;
  }

  /** Checks every limit against every matching operation. */
  public List<SloResult> check(Map<String, ResponseTimeStats.Summary> stats) {
    List<SloResult> results = new ArrayList<>();
    boolean matched = false;
    for (ResponseTimeStats.Summary s : stats.values()) {
      if (!pattern.matcher(s.operation).matches()) {
        continue;
      }
      matched = true;
      for (Limit l : limits) {
        double actual = actual(s, l.metric);
        boolean ok = l.atMost ? actual <= l.value : actual >= l.value;
        results.add(new SloResult(s.operation, l.metric, l.text, format(l.metric, actual), ok));
      }
    }
    if (!matched) {
      for (Limit l : limits) {
        results.add(new SloResult(operation, l.metric, l.text, "no such operation", false));
      }
    }
    return results;
  }

  private static double actual(ResponseTimeStats.Summary s, String metric) {
    switch (metric) {
      case "p50-ms": return s.p50;
      case "p90-ms": return s.p90;
      case "p95-ms": return s.p95;
      case "p99-ms": return s.p99;
      case "p99.9-ms": return s.p999;
      case "max-ms": return s.max;
      case "mean-ms": return s.mean;
      case "error-rate": return s.count == 0 ? 0 : (double) s.failures / s.count;
      case "max-failures": return s.failures;
      case "min-throughput": return s.throughputPerSecond;
      default: throw new IllegalStateException(metric);
    }
  }

  private static String format(String metric, double v) {
    if (metric.endsWith("-ms")) {
      return ResponseTimeStats.formatMillis(v) + " ms";
    }
    if (metric.equals("error-rate")) {
      return percent(v);
    }
    if (metric.equals("min-throughput")) {
      return String.format("%.2f/s", v);
    }
    return Long.toString((long) v);
  }

  private static String percent(double rate) {
    String p = String.format(Locale.ROOT, "%.4f", rate * 100).replaceAll("0+$", "").replaceAll("\\.$", "");
    return p + "%";
  }

  /** Checks every SLO; the results in order. */
  public static List<SloResult> checkAll(List<Slo> slos, Map<String, ResponseTimeStats.Summary> stats) {
    List<SloResult> all = new ArrayList<>();
    for (Slo slo : slos) {
      all.addAll(slo.check(stats));
    }
    return all;
  }

  /** True if every result passed. */
  public static boolean allPassed(List<SloResult> results) {
    for (SloResult r : results) {
      if (!r.passed) {
        return false;
      }
    }
    return true;
  }

  /** One limit checked against one operation. */
  public static final class SloResult {
    public final String operation;
    public final String metric;
    public final String limit;
    public final String actual;
    public final boolean passed;

    SloResult(String operation, String metric, String limit, String actual, boolean passed) {
      this.operation = operation;
      this.metric = metric;
      this.limit = limit;
      this.actual = actual;
      this.passed = passed;
    }

    Map<String, String> toMap() {
      Map<String, String> m = new LinkedHashMap<>();
      m.put("operation", operation);
      m.put("metric", metric);
      m.put("limit", limit);
      m.put("actual", actual);
      m.put("passed", Boolean.toString(passed));
      return m;
    }

    @Override
    public String toString() {
      return (passed ? "PASS" : "FAIL") + " " + operation + " " + metric + " " + actual + " (limit " + limit + ")";
    }
  }
}
