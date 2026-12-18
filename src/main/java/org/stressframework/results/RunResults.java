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

import java.io.BufferedWriter;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.stressframework.util.TimeUtils;

/**
 * The results of one run, in a folder of their own for analysis afterwards:
 * {@code <results-dir>/<yyyy-MM-dd_HH-mm-ss>_<name>/}.
 *
 * <table>
 *   <caption>Files</caption>
 *   <tr><td>{@code operations.csv.gz}</td><td>every operation: time, thread, test,
 *       operation, PASS/FAIL/SKIPPED, service and response ms, error info ({@link OperationLog})</td></tr>
 *   <tr><td>{@code events.csv}</td><td>stall watchdog events: STALLED, ABANDONED, RECOVERED</td></tr>
 *   <tr><td>{@code telemetry.jsonl}</td><td>one JSON snapshot of the telemetry data
 *       (response times, counts, stalls) per stats interval: a timeline</td></tr>
 *   <tr><td>{@code server-metrics.jsonl}</td><td>the database server's own statistics
 *       ({@link ServerSample}), sampled through the run when the adapter can read them</td></tr>
 *   <tr><td>{@code summary.csv}, {@code summary.json}</td><td>the statistics per operation and
 *       the run's details; rewritten every stats interval, final at the end</td></tr>
 *   <tr><td>{@code results.log}</td><td>the human-readable results log (unless the
 *       stress config names another file)</td></tr>
 *   <tr><td>{@code console.log}</td><td>everything printed to the console</td></tr>
 * </table>
 *
 * <p>One run is current at a time; the static helpers do nothing when there
 * is none, so testers can call them unconditionally.
 */
public final class RunResults {

  public static final String DEFAULT_DIR = "results";

  private static final DateTimeFormatter FOLDER_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
  private static volatile RunResults current;

  private final Path dir;
  private final String name;
  private final Map<String, String> runInfo = Collections.synchronizedMap(new LinkedHashMap<>());
  private final OperationLog operations;
  private final Writer events;
  private final Writer telemetry;
  private final PrintStream originalOut = System.out;
  private final PrintStream originalErr = System.err;
  private final OutputStream console;
  private volatile Supplier<Map<String, String>> extraSummary = Collections::emptyMap;
  private volatile List<Slo.SloResult> sloResults;
  /** Further sections of summary.json, already JSON, in the order added. */
  private final Map<String, String> sections = Collections.synchronizedMap(new java.util.LinkedHashMap<>());
  private boolean closed;
  private Writer serverMetrics; // opened with the first sample
  private final java.util.List<Runnable> closeHooks = new java.util.ArrayList<>();

  private RunResults(Path dir, String name, boolean logOperations) throws IOException {
    this.dir = dir;
    this.name = name;
    this.operations = logOperations ? new OperationLog(dir.resolve("operations.csv.gz")) : null;
    this.events = writer(dir.resolve("events.csv"));
    events.write("time,event,thread,test,operation,running_ms,detail\n");
    events.flush();
    this.telemetry = writer(dir.resolve("telemetry.jsonl"));
    this.console = new FileOutputStream(dir.resolve("console.log").toFile(), true);
    System.setOut(new PrintStream(new Tee(originalOut, console), true, "UTF-8"));
    System.setErr(new PrintStream(new Tee(originalErr, console), true, "UTF-8"));
    runInfo.put("name", name);
    runInfo.put("started", TimeUtils.isoTimestamp(System.currentTimeMillis()));
    runInfo.put("results_dir", dir.toAbsolutePath().toString());
  }

  private static Writer writer(Path file) throws IOException {
    return new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file.toFile()), StandardCharsets.UTF_8));
  }

  /**
   * Starts a run: creates its folder under {@code resultsDir} and makes it
   * current, closing any run still current.
   *
   * @param name a short name for the folder, e.g. the stress config's file name
   * @param logOperations whether to write {@code operations.csv.gz}
   */
  public static synchronized RunResults start(String resultsDir, String name, boolean logOperations)
      throws IOException {
    if (current != null) {
      current.close();
    }
    String safe = name == null ? "run" : name.replaceAll("\\.xml$", "").replaceAll("[^A-Za-z0-9._-]", "_");
    Path parent = Paths.get(resultsDir == null ? DEFAULT_DIR : resultsDir);
    String base = LocalDateTime.now().format(FOLDER_TIME) + "_" + safe;
    Path dir = parent.resolve(base);
    for (int i = 2; Files.exists(dir); i++) {
      dir = parent.resolve(base + "-" + i);
    }
    Files.createDirectories(dir);
    RunResults run = new RunResults(dir, safe, logOperations);
    current = run;
    Runtime.getRuntime().addShutdownHook(new Thread(run::close, "run-results-close"));
    return run;
  }

  /** The run in progress, or null. */
  public static RunResults current() {
    return current;
  }

  /** The default results folder: {@code $STRESS_HOME/results}, or {@code ./results}. */
  public static String defaultResultsDir() {
    String home = System.getProperty("STRESS_HOME", System.getenv("STRESS_HOME"));
    return home == null || home.trim().isEmpty() ? DEFAULT_DIR : Paths.get(home, DEFAULT_DIR).toString();
  }

  public Path getDir() {
    return dir;
  }

  public String getName() {
    return name;
  }

  /** Adds a detail of the run (config, host, settings...) to summary.json. */
  public void putInfo(String key, String value) {
    runInfo.put(key, value);
  }

  public Map<String, String> getInfo() {
    synchronized (runInfo) {
      return new LinkedHashMap<>(runInfo);
    }
  }

  /** The SLO results, written to summary.json (and shown in the report). */
  public void setSloResults(List<Slo.SloResult> results) {
    sloResults = results;
  }

  /**
   * Adds (or replaces) a section of summary.json, e.g. a breaking-point
   * search's steps. {@code json} must be a JSON value; the run report shows
   * the sections it knows.
   */
  public void putSummarySection(String key, String json) {
    sections.put(key, json);
  }

  /** Extra figures for summary.json, e.g. the stall watchdog's counts. */
  public void setExtraSummary(Supplier<Map<String, String>> supplier) {
    extraSummary = supplier == null ? Collections::emptyMap : supplier;
  }

  // ------------------------------------------------------------ logging

  /** Logs a finished operation to the current run's operations file, if any. */
  public static void logOperation(String thread, String test, String operation, ResultsLogEntry entry) {
    RunResults r = current;
    if (r == null || r.operations == null) {
      return;
    }
    long service = entry.getElapsedRunNanos();
    long startMillis = System.currentTimeMillis() - service / 1_000_000L;
    r.operations.log(startMillis, thread, test, operation, entry.getPassFailString(), service,
        entry.hasScheduledStart() ? entry.getElapsedTotalNanos() : -1L, entry.getInfo());
  }

  /** Logs an operation timed outside a {@link ResultsLogEntry} (e.g. a connect). */
  public static void logOperation(String thread, String test, String operation, boolean passed,
                                  long serviceNanos, String info) {
    RunResults r = current;
    if (r == null || r.operations == null) {
      return;
    }
    r.operations.log(System.currentTimeMillis() - serviceNanos / 1_000_000L, thread, test, operation,
        passed ? "PASS" : "FAIL", serviceNanos, -1L, info);
  }

  /** Logs scheduled operations that were skipped because a thread fell behind. */
  public static void logSkipped(String thread, String test, String operation, long skipped) {
    RunResults r = current;
    if (r == null || r.operations == null) {
      return;
    }
    r.operations.log(System.currentTimeMillis(), thread, test, operation, "SKIPPED", -1L, -1L,
        skipped + " operations skipped (max-backlog)");
  }

  /** Logs a stall watchdog event to events.csv. */
  public static void logEvent(String event, String thread, String test, String operation,
                              long runningNanos, String detail) {
    RunResults r = current;
    if (r == null) {
      return;
    }
    r.writeEvent(event, thread, test, operation, runningNanos, detail);
  }

  private synchronized void writeEvent(String event, String thread, String test, String operation,
                                       long runningNanos, String detail) {
    if (closed) {
      return;
    }
    try {
      events.write(TimeUtils.isoTimestamp(System.currentTimeMillis()) + "," + event + "," + Csv.field(thread)
          + "," + Csv.field(test) + "," + Csv.field(operation) + "," + (runningNanos < 0 ? "" : Csv.millis(runningNanos)) + ","
          + Csv.field(detail) + "\n");
      events.flush();
    } catch (IOException e) {
      originalErr.println("events.csv failed: " + e.getMessage());
    }
  }

  /** Appends a timestamped snapshot of the telemetry data to telemetry.jsonl. */
  public synchronized void appendTelemetry(Map<String, String> data) {
    if (closed) {
      return;
    }
    StringBuilder sb = new StringBuilder("{\"time\":")
        .append(Csv.json(TimeUtils.isoTimestamp(System.currentTimeMillis()))).append(",\"data\":{");
    boolean first = true;
    for (Map.Entry<String, String> e : data.entrySet()) {
      if (!first) {
        sb.append(',');
      }
      first = false;
      sb.append(Csv.json(e.getKey())).append(':').append(Csv.json(e.getValue()));
    }
    sb.append("}}\n");
    try {
      telemetry.write(sb.toString());
      telemetry.flush();
    } catch (IOException e) {
      originalErr.println("telemetry.jsonl failed: " + e.getMessage());
    }
  }

  /** Appends a database server's sample to server-metrics.jsonl. */
  synchronized void appendServerSample(String server, ServerSample sample) {
    if (closed) {
      return;
    }
    try {
      if (serverMetrics == null) {
        serverMetrics = writer(dir.resolve("server-metrics.jsonl"));
      }
      serverMetrics.write(sample.toJson(TimeUtils.isoTimestamp(System.currentTimeMillis()), server) + "\n");
      serverMetrics.flush();
    } catch (IOException e) {
      originalErr.println("server-metrics.jsonl failed: " + e.getMessage());
    }
  }

  /**
   * Runs {@code hook} when the run closes, before the final summary is
   * written: e.g. to stop sampling and add a summary section.
   */
  public void addCloseHook(Runnable hook) {
    synchronized (closeHooks) {
      closeHooks.add(hook);
    }
  }

  // ------------------------------------------------------------ summaries

  private static final String SUMMARY_HEADER = "operation,paced,count,failures,skipped,min_ms,mean_ms,"
      + "p50_ms,p90_ms,p95_ms,p99_ms,p999_ms,max_ms,svc_p50_ms,svc_p99_ms,svc_max_ms,throughput_per_sec";

  /**
   * Writes summary.csv and summary.json from the current statistics. Called
   * every stats interval and at the end, so a run that dies still has one.
   */
  public synchronized void writeSummary() {
    if (closed) {
      return;
    }
    Map<String, ResponseTimeStats.Summary> stats = ResponseTimeStats.global().summaries();
    StringBuilder csv = new StringBuilder(SUMMARY_HEADER).append('\n');
    StringBuilder ops = new StringBuilder();
    for (ResponseTimeStats.Summary s : stats.values()) {
      csv.append(Csv.field(s.operation)).append(',').append(s.isPaced()).append(',').append(s.count).append(',')
          .append(s.failures).append(',').append(s.skipped).append(',').append(Csv.millis(s.min)).append(',')
          .append(Csv.millis(s.mean)).append(',').append(Csv.millis(s.p50)).append(',')
          .append(Csv.millis(s.p90)).append(',').append(Csv.millis(s.p95)).append(',')
          .append(Csv.millis(s.p99)).append(',').append(Csv.millis(s.p999)).append(',')
          .append(Csv.millis(s.max)).append(',')
          .append(s.isPaced() ? Csv.millis(s.service.p50) : "").append(',')
          .append(s.isPaced() ? Csv.millis(s.service.p99) : "").append(',')
          .append(s.isPaced() ? Csv.millis(s.service.max) : "").append(',')
          .append(String.format("%.2f", s.throughputPerSecond)).append('\n');
      if (ops.length() > 0) {
        ops.append(",\n");
      }
      ops.append("    {\"operation\":").append(Csv.json(s.operation))
          .append(",\"paced\":").append(s.isPaced())
          .append(",\"count\":").append(s.count)
          .append(",\"failures\":").append(s.failures)
          .append(",\"skipped\":").append(s.skipped)
          .append(",\"min_ms\":").append(Csv.millis(s.min))
          .append(",\"mean_ms\":").append(Csv.millis(s.mean))
          .append(",\"p50_ms\":").append(Csv.millis(s.p50))
          .append(",\"p90_ms\":").append(Csv.millis(s.p90))
          .append(",\"p95_ms\":").append(Csv.millis(s.p95))
          .append(",\"p99_ms\":").append(Csv.millis(s.p99))
          .append(",\"p999_ms\":").append(Csv.millis(s.p999))
          .append(",\"max_ms\":").append(Csv.millis(s.max));
      if (s.isPaced()) {
        ops.append(",\"svc_p50_ms\":").append(Csv.millis(s.service.p50))
            .append(",\"svc_p99_ms\":").append(Csv.millis(s.service.p99))
            .append(",\"svc_max_ms\":").append(Csv.millis(s.service.max));
      }
      ops.append(",\"throughput_per_sec\":").append(String.format("%.2f", s.throughputPerSecond)).append('}');
    }
    StringBuilder json = new StringBuilder("{\n  \"run\": ").append(jsonObject(getInfo()));
    Map<String, String> extra = extraSummary.get();
    if (!extra.isEmpty()) {
      json.append(",\n  \"stalls\": ").append(jsonObject(extra));
    }
    if (operations != null) {
      json.append(",\n  \"operations_logged\": ").append(operations.getWritten());
    }
    List<Slo.SloResult> slo = sloResults;
    if (slo != null && !slo.isEmpty()) {
      json.append(",\n  \"slo_passed\": ").append(Slo.allPassed(slo)).append(",\n  \"slos\": [");
      for (int i = 0; i < slo.size(); i++) {
        json.append(i == 0 ? "\n    " : ",\n    ").append(jsonObject(slo.get(i).toMap()));
      }
      json.append("\n  ]");
    }
    synchronized (sections) {
      for (Map.Entry<String, String> e : sections.entrySet()) {
        json.append(",\n  ").append(Csv.json(e.getKey())).append(": ").append(e.getValue());
      }
    }
    json.append(",\n  \"operations\": [\n").append(ops).append("\n  ]\n}\n");
    writeAtomically("summary.csv", csv.toString());
    writeAtomically("summary.json", json.toString());
  }

  private static String jsonObject(Map<String, String> map) {
    StringBuilder sb = new StringBuilder("{");
    boolean first = true;
    for (Map.Entry<String, String> e : map.entrySet()) {
      if (!first) {
        sb.append(", ");
      }
      first = false;
      sb.append(Csv.json(e.getKey())).append(": ").append(Csv.json(e.getValue()));
    }
    return sb.append('}').toString();
  }

  /** Writes a file via a temporary one, so a reader never sees half of it. */
  private void writeAtomically(String fileName, String content) {
    Path target = dir.resolve(fileName);
    Path tmp = dir.resolve(fileName + ".tmp");
    try {
      Files.write(tmp, content.getBytes(StandardCharsets.UTF_8));
      Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } catch (IOException e) {
      originalErr.println(fileName + " failed: " + e.getMessage());
    }
  }

  // ------------------------------------------------------------ end

  /** Writes the final summary, closes every file and restores the console. Safe to call twice. */
  public void close() {
    java.util.List<Runnable> hooks;
    synchronized (closeHooks) {
      hooks = new java.util.ArrayList<>(closeHooks);
      closeHooks.clear();
    }
    for (Runnable hook : hooks) {
      try {
        hook.run();
      } catch (RuntimeException e) {
        originalErr.println("closing the run: " + e);
      }
    }
    synchronized (this) {
      if (closed) {
        return;
      }
      runInfo.put("ended", TimeUtils.isoTimestamp(System.currentTimeMillis()));
      writeSummary();
      closed = true;
    }
    if (operations != null) {
      operations.close();
    }
    try {
      events.close();
      telemetry.close();
      synchronized (this) {
        if (serverMetrics != null) {
          serverMetrics.close();
        }
      }
    } catch (IOException e) {
      originalErr.println("closing results failed: " + e.getMessage());
    }
    System.setOut(originalOut);
    System.setErr(originalErr);
    try {
      console.close();
    } catch (IOException ignored) {
      // nothing more to do
    }
    try {
      originalOut.println("report (open in a browser): " + RunReport.write(dir).toAbsolutePath().toUri());
    } catch (IOException | RuntimeException e) {
      originalErr.println("writing report.html failed: " + e);
    }
    synchronized (RunResults.class) {
      if (current == this) {
        current = null;
      }
    }
  }

  /** Copies console output to the run's console.log as well. */
  private static final class Tee extends OutputStream {
    private final OutputStream a;
    private final OutputStream b;

    Tee(OutputStream a, OutputStream b) {
      this.a = a;
      this.b = b;
    }

    @Override
    public void write(int c) throws IOException {
      a.write(c);
      b.write(c);
    }

    @Override
    public void write(byte[] buf, int off, int len) throws IOException {
      a.write(buf, off, len);
      b.write(buf, off, len);
    }

    @Override
    public void flush() throws IOException {
      a.flush();
      b.flush();
    }
  }
}
