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

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Compares two runs from their {@code summary.json} and flags regressions:
 *
 * <pre>
 * java -jar stampede.jar -compare results/&lt;baseline run&gt; results/&lt;new run&gt; [-threshold 10] [-min-ms 0.5]
 * java -jar stampede.jar -compare results/&lt;new run&gt;     (against the previous run of the same config)
 * </pre>
 *
 * <p>A regression is p50, p99 or p99.9 up by more than {@code threshold}
 * percent and by at least {@code min-ms} milliseconds (so sub-millisecond
 * noise does not count), throughput down by more than {@code threshold}
 * percent, or the error rate up by more than 0.1 percentage points. A
 * percentile is only judged when both runs have enough operations for it
 * to mean something (see {@link #minCount}): with 100 operations "p99.9" is
 * simply the slowest one, and run-to-run noise would be flagged.
 * Response times are compared for rate-paced operations, service times
 * otherwise. Exit code 3 when there is a regression.
 */
public final class RunCompare {

  public static final double DEFAULT_THRESHOLD_PCT = 10.0;
  public static final double DEFAULT_MIN_MS = 0.5;
  /** Error-rate increase (as a fraction) that counts as a regression: 0.1 percentage points. */
  static final double ERROR_RATE_STEP = 0.001;
  /** Names listed for operations found in only one run, at most. */
  private static final int MAX_ONLY_NAMES = 6;

  /**
   * Operations each run needs before a figure is judged: ten beyond the
   * percentile for p99 and p99.9, 100 for p50, and 1,000 for throughput (an
   * operation picked at random, such as one query type of a mix, varies by
   * several percent from run to run on its own below that).
   */
  static long minCount(String figure) {
    switch (figure) {
      case "p99": case "throughput": return 1_000;
      case "p99.9": return 10_000;
      default: return 100;
    }
  }

  private RunCompare() {
  }

  /** One run's figures for one operation. */
  static final class Figures {
    double count;
    double failures;
    double p50;
    double p99;
    double p999;
    double throughput;

    double errorRate() {
      return count > 0 ? failures / count : 0;
    }
  }

  /** A run's summary: its details and figures per operation. */
  static final class Run {
    final Path dir;
    final Map<String, Object> info;
    final Map<String, Figures> ops = new TreeMap<>();

    Run(Path dir, Map<String, Object> summary) {
      this.dir = dir;
      this.info = Json.obj(summary.get("run"));
      for (Object o : Json.list(summary.get("operations"))) {
        Map<String, Object> m = Json.obj(o);
        Figures f = new Figures();
        f.count = Json.num(m.get("count"));
        f.failures = Json.num(m.get("failures"));
        f.p50 = Json.num(m.get("p50_ms"));
        f.p99 = Json.num(m.get("p99_ms"));
        f.p999 = Json.num(m.get("p999_ms"));
        f.throughput = Json.num(m.get("throughput_per_sec"));
        ops.put(Json.str(m.get("operation")), f);
      }
    }

    static Run load(Path dirOrFile) throws IOException {
      Path file = Files.isDirectory(dirOrFile) ? dirOrFile.resolve("summary.json") : dirOrFile;
      if (!Files.isRegularFile(file)) {
        throw new IOException("no summary.json in " + dirOrFile);
      }
      Path dir = Files.isDirectory(dirOrFile) ? dirOrFile : file.getParent();
      return new Run(dir, Json.parseObject(new String(Files.readAllBytes(file), StandardCharsets.UTF_8)));
    }

    String label() {
      return dir.getFileName() + "  (" + Json.str(info.get("started")) + ")";
    }
  }

  /** The comparison of one operation. */
  public static final class Row {
    public final String operation;
    final Figures a;
    final Figures b;
    public final List<String> regressions = new ArrayList<>();

    Row(String operation, Figures a, Figures b) {
      this.operation = operation;
      this.a = a;
      this.b = b;
    }
  }

  /** Compares baseline {@code a} with {@code b}. */
  static List<Row> compare(Run a, Run b, double thresholdPct, double minMs) {
    List<Row> rows = new ArrayList<>();
    TreeMap<String, Boolean> names = new TreeMap<>();
    a.ops.keySet().forEach(n -> names.put(n, true));
    b.ops.keySet().forEach(n -> names.put(n, true));
    for (String op : names.keySet()) {
      Row r = new Row(op, a.ops.get(op), b.ops.get(op));
      if (r.a != null && r.b != null) {
        latency(r, "p50", r.a.p50, r.b.p50, thresholdPct, minMs);
        latency(r, "p99", r.a.p99, r.b.p99, thresholdPct, minMs);
        latency(r, "p99.9", r.a.p999, r.b.p999, thresholdPct, minMs);
        if (r.b.errorRate() - r.a.errorRate() > ERROR_RATE_STEP) {
          r.regressions.add("errors");
        }
        if (enough(r, "throughput") && r.a.throughput > 0 && pct(r.a.throughput, r.b.throughput) < -thresholdPct) {
          r.regressions.add("throughput");
        }
      }
      rows.add(r);
    }
    return rows;
  }

  private static boolean enough(Row r, String figure) {
    long need = minCount(figure);
    return r.a.count >= need && r.b.count >= need;
  }

  private static void latency(Row r, String name, double a, double b, double thresholdPct, double minMs) {
    if (enough(r, name) && b - a >= minMs && pct(a, b) > thresholdPct) {
      r.regressions.add(name);
    }
  }

  static double pct(double a, double b) {
    return a == 0 ? (b == 0 ? 0 : Double.POSITIVE_INFINITY) : (b - a) / a * 100.0;
  }

  /** Command line: {@code [baseline] run [-threshold pct] [-min-ms ms]}. Returns the exit code. */
  public static int main(List<String> args, PrintStream out) {
    List<String> runs = new ArrayList<>();
    double threshold = DEFAULT_THRESHOLD_PCT;
    double minMs = DEFAULT_MIN_MS;
    for (int i = 0; i < args.size(); i++) {
      switch (args.get(i)) {
        case "-threshold": threshold = Double.parseDouble(args.get(++i)); break;
        case "-min-ms": minMs = Double.parseDouble(args.get(++i)); break;
        default: runs.add(args.get(i));
      }
    }
    try {
      Path bPath;
      Path aPath;
      if (runs.size() == 1) {
        bPath = Paths.get(runs.get(0));
        aPath = previousRun(bPath);
        if (aPath == null) {
          out.println("no earlier run of the same config next to " + bPath + " to compare with");
          return 2;
        }
      } else if (runs.size() == 2) {
        aPath = Paths.get(runs.get(0));
        bPath = Paths.get(runs.get(1));
      } else {
        out.println("usage: -compare [baseline-run] run [-threshold " + DEFAULT_THRESHOLD_PCT + "] [-min-ms "
            + DEFAULT_MIN_MS + "]");
        return 2;
      }
      return compareRuns(aPath, bPath, threshold, minMs, out) ? 3 : 0;
    } catch (IOException | RuntimeException e) {
      out.println("compare failed: " + e.getMessage());
      return 1;
    }
  }

  /**
   * Compares run folder {@code a} (the baseline) with {@code b} and prints
   * the table to {@code out}.
   *
   * @return true if anything regressed
   */
  public static boolean compareRuns(Path a, Path b, double thresholdPct, double minMs, PrintStream out)
      throws IOException {
    Run ra = Run.load(a);
    Run rb = Run.load(b);
    List<Row> rows = compare(ra, rb, thresholdPct, minMs);
    print(ra, rb, rows, thresholdPct, minMs, out);
    return rows.stream().anyMatch(r -> !r.regressions.isEmpty());
  }

  /**
   * The run folder before {@code run} with the same config name: folders
   * are named {@code <yyyy-MM-dd_HH-mm-ss>_<name>}, so they sort by time.
   */
  static Path previousRun(Path run) throws IOException {
    Path abs = run.toAbsolutePath().normalize();
    String folder = abs.getFileName().toString();
    if (folder.length() < 20) {
      return null;
    }
    String name = folder.substring(20).replaceFirst("-\\d+$", "");
    try (Stream<Path> s = Files.list(abs.getParent())) {
      List<Path> same = s.filter(Files::isDirectory)
          .filter(p -> {
            String f = p.getFileName().toString();
            return f.length() > 20 && f.substring(20).replaceFirst("-\\d+$", "").equals(name)
                && Files.isRegularFile(p.resolve("summary.json"));
          })
          .sorted()
          .collect(Collectors.toList());
      int i = same.indexOf(abs);
      return i > 0 ? same.get(i - 1) : null;
    }
  }

  private static void print(Run a, Run b, List<Row> rows, double threshold, double minMs, PrintStream out) {
    out.println("baseline (A): " + a.label());
    out.println("compared (B): " + b.label());
    out.println(String.format(Locale.ROOT, "regression: p50/p99/p99.9 up more than %.0f%% and %s ms, throughput down"
        + " more than %.0f%%, or errors up more than %.1f points", threshold, ResponseTimeStats.formatMillis(minMs),
        threshold, ERROR_RATE_STEP * 100));
    out.println("judged only with enough operations in both runs: p50 " + minCount("p50") + ", p99 " + minCount("p99")
        + ", p99.9 " + minCount("p99.9") + ", throughput " + minCount("throughput") + " (fewer is noise)");
    out.println();
    int w = Math.max(9, rows.stream().filter(r -> r.a != null && r.b != null)
        .mapToInt(r -> r.operation.length()).max().orElse(9));
    String fmt = "%-" + w + "s  %22s  %22s  %22s  %17s  %22s  %s%n";
    out.printf(Locale.ROOT, fmt, "operation", "p50 ms  A > B", "p99 ms  A > B", "p99.9 ms  A > B", "errors  A > B",
        "per sec  A > B", "");
    for (Row r : rows) {
      if (r.a == null || r.b == null) {
        continue;
      }
      out.printf(Locale.ROOT, fmt, r.operation,
          change(r.a.p50, r.b.p50), change(r.a.p99, r.b.p99), change(r.a.p999, r.b.p999),
          String.format(Locale.ROOT, "%s > %s", percent(r.a.errorRate()), percent(r.b.errorRate())),
          change(r.a.throughput, r.b.throughput),
          r.regressions.isEmpty() ? "" : "REGRESSION: " + String.join(", ", r.regressions));
    }
    only(rows, true, out);
    only(rows, false, out);
    long bad = rows.stream().filter(r -> !r.regressions.isEmpty()).count();
    out.println();
    out.println(bad == 0 ? "no regressions" : bad + " operation" + (bad == 1 ? "" : "s") + " regressed");
  }

  /** One line for the operations found in only one of the runs (e.g. randomly generated queries). */
  private static void only(List<Row> rows, boolean inA, PrintStream out) {
    List<String> names = rows.stream().filter(r -> inA ? r.b == null : r.a == null)
        .map(r -> r.operation).collect(Collectors.toList());
    if (names.isEmpty()) {
      return;
    }
    String shown = String.join(", ", names.subList(0, Math.min(MAX_ONLY_NAMES, names.size())))
        + (names.size() > MAX_ONLY_NAMES ? ", ..." : "");
    out.println("only in " + (inA ? "A" : "B") + " (" + names.size() + "): " + shown);
  }

  private static String change(double a, double b) {
    double p = pct(a, b);
    String delta = Double.isInfinite(p) ? "new" : String.format(Locale.ROOT, "%+.0f%%", p);
    return ResponseTimeStats.formatMillis(a) + " > " + ResponseTimeStats.formatMillis(b) + " " + delta;
  }

  private static String percent(double rate) {
    return String.format(Locale.ROOT, "%.2f%%", rate * 100);
  }
}
