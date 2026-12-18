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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.GZIPInputStream;

import org.HdrHistogram.Histogram;

/**
 * Builds {@code report.html} for a run folder: a single self-contained page
 * (no external scripts, styles or fonts, so it can be published anywhere)
 * with the run's details, SLO results, the statistics table, stall events
 * and charts over time of throughput, p50/p99 and errors per operation.
 *
 * <p>The charts come from {@code operations.csv.gz}: percentiles are worked
 * out for each time window, not taken from the cumulative figures in
 * telemetry.jsonl. Written at the end of every run;
 * {@code java -jar stampede.jar -report <run folder>} rebuilds it.
 */
public final class RunReport {

  /** Windows a chart is cut into, at most. */
  static final int MAX_WINDOWS = 200;
  private static final long[] WINDOW_STEPS = {1, 2, 5, 10, 15, 30, 60, 120, 300, 600, 900, 1800, 3600};
  private static final String TEMPLATE = "report-template.html";
  private static final String DATA_MARKER = "/*REPORT_DATA*/null";

  private RunReport() {
  }

  /** Command line: {@code -report <run folder> ...}. Returns the exit code. */
  public static int main(List<String> args, PrintStream out) {
    if (args.isEmpty()) {
      out.println("usage: -report results/<run folder> ...");
      return 2;
    }
    int code = 0;
    for (String a : args) {
      try {
        out.println("report (open in a browser): " + write(Paths.get(a)).toAbsolutePath().toUri());
      } catch (IOException | RuntimeException e) {
        out.println("report for " + a + " failed: " + e.getMessage());
        code = 1;
      }
    }
    return code;
  }

  /** Writes {@code report.html} in the run folder and returns its path. */
  public static Path write(Path runDir) throws IOException {
    Path summaryFile = runDir.resolve("summary.json");
    if (!Files.isRegularFile(summaryFile)) {
      throw new IOException("no summary.json in " + runDir);
    }
    String summary = new String(Files.readAllBytes(summaryFile), StandardCharsets.UTF_8).trim();
    Map<String, Object> parsed = Json.parseObject(summary);
    LocalDateTime started = parseTime(Json.str(Json.obj(parsed.get("run")).get("started")));

    Timeline timeline = Timeline.read(runDir.resolve("operations.csv.gz"), started);
    List<Map<String, String>> events = readEvents(runDir.resolve("events.csv"));

    StringBuilder data = new StringBuilder();
    data.append("{\"summary\":").append(summary);
    data.append(",\"generated\":").append(Csv.json(LocalDateTime.now().toString()));
    data.append(",\"window_sec\":").append(timeline.windowSec);
    data.append(",\"windows\":").append(timeline.windows);
    data.append(",\"series\":");
    timeline.appendJson(data);
    data.append(",\"events\":[");
    for (int i = 0; i < events.size(); i++) {
      Map<String, String> e = events.get(i);
      LocalDateTime t = parseTime(e.get("time"));
      double sec = t == null || timeline.start == null ? 0 : Duration.between(timeline.start, t).toMillis() / 1000.0;
      data.append(i == 0 ? "" : ",").append("{\"t\":").append(String.format(Locale.ROOT, "%.3f", sec));
      for (Map.Entry<String, String> f : e.entrySet()) {
        data.append(',').append(Csv.json(f.getKey())).append(':').append(Csv.json(f.getValue()));
      }
      data.append('}');
    }
    data.append("]");
    data.append(",\"server\":[");
    appendServerSamples(data, runDir.resolve("server-metrics.jsonl"), timeline.start);
    data.append("]}");

    // the data sits in a <script> element: "</" would end it early
    String json = data.toString().replace("</", "<\\/");
    String html = template().replace(DATA_MARKER, json);
    Path report = runDir.resolve("report.html");
    Path tmp = runDir.resolve("report.html.tmp");
    Files.write(tmp, html.getBytes(StandardCharsets.UTF_8));
    Files.move(tmp, report, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    return report;
  }

  private static String template() throws IOException {
    try (InputStream in = RunReport.class.getResourceAsStream(TEMPLATE)) {
      if (in == null) {
        throw new IOException(TEMPLATE + " is missing from the jar");
      }
      java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
      byte[] b = new byte[8192];
      for (int n; (n = in.read(b)) > 0; ) {
        buf.write(b, 0, n);
      }
      String t = buf.toString(StandardCharsets.UTF_8.name());
      if (!t.contains(DATA_MARKER)) {
        throw new IOException(TEMPLATE + " has no data marker");
      }
      return t;
    }
  }

  static LocalDateTime parseTime(String s) {
    if (s == null || s.isEmpty()) {
      return null;
    }
    try {
      return LocalDateTime.parse(s);
    } catch (DateTimeParseException e) {
      return null;
    }
  }

  /** events.csv as maps keyed by its header. */
  /** Each line of server-metrics.jsonl, with {@code t}: seconds from the start of the run. */
  private static void appendServerSamples(StringBuilder data, Path file, LocalDateTime start) throws IOException {
    if (!Files.isRegularFile(file)) {
      return;
    }
    boolean first = true;
    for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
      line = line.trim();
      if (!line.startsWith("{")) {
        continue;
      }
      LocalDateTime t;
      try {
        t = parseTime(Json.str(Json.parseObject(line).get("time")));
      } catch (RuntimeException e) {
        continue; // a line cut short when the run was killed
      }
      if (t == null || start == null) {
        continue;
      }
      double sec = Duration.between(start, t).toMillis() / 1000.0;
      data.append(first ? "" : ",").append("{\"t\":").append(String.format(Locale.ROOT, "%.3f", sec))
          .append(',').append(line.substring(1));
      first = false;
    }
  }

  static List<Map<String, String>> readEvents(Path file) throws IOException {
    List<Map<String, String>> events = new ArrayList<>();
    if (!Files.isRegularFile(file)) {
      return events;
    }
    List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
    if (lines.isEmpty()) {
      return events;
    }
    List<String> header = Csv.split(lines.get(0));
    for (String line : lines.subList(1, lines.size())) {
      if (line.isEmpty()) {
        continue;
      }
      List<String> f = Csv.split(line);
      Map<String, String> m = new java.util.LinkedHashMap<>();
      for (int i = 0; i < header.size(); i++) {
        m.put(header.get(i), i < f.size() ? f.get(i) : "");
      }
      events.add(m);
    }
    return events;
  }

  /** Per-window counts and percentiles for each operation. */
  static final class Timeline {
    LocalDateTime start;
    long windowSec = 1;
    int windows;
    final Map<String, List<Window>> byOp = new TreeMap<>();

    /** One operation in one window. */
    static final class Window {
      final Histogram histogram = new Histogram(3);
      long count;
      long failures;
      long skipped;
    }

    /** A row of operations.csv.gz: seconds since the start, operation, result, ms. */
    private static final class Row {
      final double sec;
      final String op;
      final String result;
      final double ms;

      Row(double sec, String op, String result, double ms) {
        this.sec = sec;
        this.op = op;
        this.result = result;
        this.ms = ms;
      }
    }

    static Timeline read(Path file, LocalDateTime started) throws IOException {
      Timeline t = new Timeline();
      t.start = started;
      if (!Files.isRegularFile(file)) {
        return t;
      }
      // pass 1: the run's length picks the window; the rows are kept compactly
      List<Row> rows = new ArrayList<>();
      Map<String, String> names = new HashMap<>();
      double last = 0;
      try (BufferedReader r = new BufferedReader(new InputStreamReader(
          new GZIPInputStream(Files.newInputStream(file)), StandardCharsets.UTF_8))) {
        String line = r.readLine(); // header
        while ((line = readCompleteLine(r)) != null) {
          List<String> f = Csv.split(line);
          if (f.size() < 7) {
            continue;
          }
          LocalDateTime time = parseTime(f.get(0));
          if (time == null) {
            continue;
          }
          if (t.start == null) {
            t.start = time;
          }
          double sec = Math.max(0, Duration.between(t.start, time).toMillis() / 1000.0);
          String op = names.computeIfAbsent(f.get(3), k -> k);
          String resp = f.get(6);
          double ms = parseDouble(resp.isEmpty() ? f.get(5) : resp);
          rows.add(new Row(sec, op, f.get(4), ms));
          last = Math.max(last, sec);
        }
      } catch (java.io.EOFException e) {
        // a run that is still writing, or was killed: use what is there
      }
      for (long step : WINDOW_STEPS) {
        t.windowSec = step;
        if (Math.floor(last / step) + 1 <= MAX_WINDOWS) {
          break;
        }
      }
      t.windows = (int) Math.floor(last / t.windowSec) + 1;
      for (Row row : rows) {
        List<Window> ws = t.byOp.computeIfAbsent(row.op, k -> new ArrayList<>());
        int i = Math.min(t.windows - 1, (int) (row.sec / t.windowSec));
        while (ws.size() <= i) {
          ws.add(null);
        }
        Window w = ws.get(i);
        if (w == null) {
          w = new Window();
          ws.set(i, w);
        }
        if ("SKIPPED".equals(row.result)) {
          w.skipped++;
          continue;
        }
        w.count++;
        if (!"PASS".equals(row.result)) {
          w.failures++;
        }
        if (!Double.isNaN(row.ms)) {
          w.histogram.recordValue(Math.max(0, Math.round(row.ms * 1000)));
        }
      }
      return t;
    }

    /** The next CSV record, or null at the end. */
    private static String readCompleteLine(BufferedReader r) throws IOException {
      String line = r.readLine();
      if (line == null) {
        return null;
      }
      // a quoted field may hold a line break: join until the quotes balance
      while (quotes(line) % 2 == 1) {
        String more = r.readLine();
        if (more == null) {
          break;
        }
        line = line + "\n" + more;
      }
      return line;
    }

    private static int quotes(String s) {
      int n = 0;
      for (int i = 0; i < s.length(); i++) {
        if (s.charAt(i) == '"') {
          n++;
        }
      }
      return n;
    }

    void appendJson(StringBuilder sb) {
      sb.append('{');
      boolean first = true;
      for (Map.Entry<String, List<Window>> e : byOp.entrySet()) {
        sb.append(first ? "" : ",").append(Csv.json(e.getKey())).append(":{");
        first = false;
        List<Window> ws = e.getValue();
        StringBuilder n = new StringBuilder();
        StringBuilder fail = new StringBuilder();
        StringBuilder skip = new StringBuilder();
        StringBuilder p50 = new StringBuilder();
        StringBuilder p99 = new StringBuilder();
        StringBuilder max = new StringBuilder();
        for (int i = 0; i < windows; i++) {
          Window w = i < ws.size() ? ws.get(i) : null;
          String sep = i == 0 ? "" : ",";
          boolean timed = w != null && w.histogram.getTotalCount() > 0;
          n.append(sep).append(w == null ? 0 : w.count);
          fail.append(sep).append(w == null ? 0 : w.failures);
          skip.append(sep).append(w == null ? 0 : w.skipped);
          p50.append(sep).append(timed ? ms(w, 50) : "null");
          p99.append(sep).append(timed ? ms(w, 99) : "null");
          max.append(sep).append(timed ? millis(w.histogram.getMaxValue()) : "null");
        }
        sb.append("\"n\":[").append(n).append("],\"fail\":[").append(fail).append("],\"skip\":[").append(skip)
            .append("],\"p50\":[").append(p50).append("],\"p99\":[").append(p99).append("],\"max\":[").append(max)
            .append("]}");
      }
      sb.append('}');
    }

    private static String ms(Window w, double pct) {
      return millis(Math.min(w.histogram.getValueAtPercentile(pct), w.histogram.getMaxValue()));
    }

    private static String millis(long micros) {
      return String.format(Locale.ROOT, "%.3f", micros / 1000.0);
    }
  }

  private static double parseDouble(String s) {
    try {
      return Double.parseDouble(s);
    } catch (NumberFormatException e) {
      return Double.NaN;
    }
  }
}
