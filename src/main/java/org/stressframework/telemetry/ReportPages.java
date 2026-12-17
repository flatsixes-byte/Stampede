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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.stressframework.results.RunCompare;
import org.stressframework.results.RunIndex;
import org.stressframework.results.RunReport;

/**
 * The telemetry page's run reports: a list of this run and earlier ones
 * from the results directory, with their reports and files, a comparison
 * of any two, and a report of the current run so far.
 *
 * <pre>
 * /Reports                 the runs, newest first
 * /runs/&lt;run&gt;/          a run's files
 * /runs/&lt;run&gt;/&lt;file&gt;    one of them (report.html, summary.json, ...)
 * /Compare?a=&lt;run&gt;&amp;b=&lt;run&gt;  the -compare table for two runs
 * /LiveReport              builds the current run's report from what it has logged so far
 * </pre>
 *
 * <p>Only the known files of folders named like run folders are served.
 */
final class ReportPages {

  /** Runs listed, at most. */
  static final int MAX_RUNS = 200;

  private final TelemetryWatcher watcher;
  private volatile Path resultsDir;
  private volatile Path currentRun;

  ReportPages(TelemetryWatcher watcher, Path resultsDir) {
    this.watcher = watcher;
    this.resultsDir = resultsDir;
  }

  void setResultsDir(Path dir) {
    resultsDir = dir;
  }

  void setCurrentRun(Path run) {
    currentRun = run;
  }

  void register(HttpServer server) {
    server.createContext("/Reports", this::handleList);
    server.createContext("/runs/", this::handleRunFile);
    server.createContext("/Compare", this::handleCompare);
    server.createContext("/LiveReport", this::handleLiveReport);
  }

  // ---------------------------------------------------------------- the list

  private void handleList(HttpExchange ex) throws IOException {
    Path dir = resultsDir;
    List<RunIndex.Run> runs = RunIndex.list(dir, MAX_RUNS);
    StringBuilder b = new StringBuilder(watcher.systemInfo());
    Path current = currentRun;
    if (current != null) {
      b.append("<p><b>This run:</b> ").append(link("/runs/" + current.getFileName() + "/", current.getFileName().toString()))
          .append(" &nbsp; <a href=\"/LiveReport\">report so far</a> (built now from what it has logged;"
              + " the full report is written when the run ends)</p>");
    }
    b.append("<p>Runs in <code>").append(TelemetryWatcher.esc(dir.toAbsolutePath().toString())).append("</code>, newest first.");
    if (runs.size() >= 2) {
      b.append(" Pick a baseline <b>A</b> and a run <b>B</b> to compare.");
    }
    b.append("</p>");
    if (runs.isEmpty()) {
      respond(ex, b.append("<p>No runs yet.</p>"));
      return;
    }
    b.append("<form action=\"/Compare\" method=\"get\"><table><tr><th>A</th><th>B</th><th>Started</th><th>Run</th>"
        + "<th>Duration</th><th>Operations</th><th>Failures</th><th>SLOs</th><th>Stalls</th><th>Report</th><th>Files</th></tr>");
    for (int i = 0; i < runs.size(); i++) {
      RunIndex.Run r = runs.get(i);
      String f = TelemetryWatcher.esc(r.folder);
      b.append("<tr>")
          .append("<td><input type=\"radio\" name=\"a\" value=\"").append(f).append('"').append(i == 1 ? " checked" : "")
          .append(" aria-label=\"baseline ").append(f).append("\"></td>")
          .append("<td><input type=\"radio\" name=\"b\" value=\"").append(f).append('"').append(i == 0 ? " checked" : "")
          .append(" aria-label=\"compare ").append(f).append("\"></td>")
          .append(td(r.started.replace('T', ' ')))
          .append(td(r.name))
          .append(td(r.isOpen() ? (r.folder.equals(current == null ? null : current.getFileName().toString())
              ? "running" : "not closed") : duration(r.seconds)))
          .append(tdNum(r.operations))
          .append(r.failures != null && r.failures > 0 ? "<td style=\"background:#fdd\">" + r.failures + "</td>" : tdNum(r.failures))
          .append(r.sloPassed == null ? td("") : r.sloPassed ? "<td>&#10003; passed</td>"
              : "<td style=\"background:#fdd\">&#10007; failed</td>")
          .append(r.stalled != null && r.stalled > 0 ? "<td style=\"background:#fdd\">" + r.stalled + "</td>" : tdNum(r.stalled))
          .append("<td>").append(r.hasReport ? link("/runs/" + r.folder + "/report.html", "report") : "").append("</td>")
          .append("<td>").append(link("/runs/" + r.folder + "/", "files")).append("</td>")
          .append("</tr>");
    }
    b.append("</table>");
    if (runs.size() >= 2) {
      b.append("<p><button type=\"submit\">Compare A with B</button></p>");
    }
    b.append("</form><p>Operations and failures count whole operations; CRUD steps and connects are inside them.</p>");
    respond(ex, b);
      return;
  }

  // ---------------------------------------------------------------- files

  private void handleRunFile(HttpExchange ex) throws IOException {
    // /runs/<folder>/<file>
    String[] parts = ex.getRequestURI().getPath().substring("/runs/".length()).split("/", -1);
    Path dir = resultsDir;
    if (parts.length == 2 && parts[1].isEmpty()) {
      Path run = RunIndex.runDir(dir, parts[0]);
      if (run == null) {
        TelemetryWatcher.respond(ex, 404, "text/plain", "no such run");
        return;
      }
      StringBuilder b = new StringBuilder(watcher.systemInfo()).append("<p>").append(link("/Reports", "all runs"))
          .append("</p><table><tr><th>File</th><th>Size</th></tr>");
      for (String name : RunIndex.fileNames()) {
        Path f = run.resolve(name);
        if (Files.isRegularFile(f)) {
          b.append("<tr><td>").append(link("/runs/" + parts[0] + "/" + name, name)).append("</td><td>")
              .append(size(Files.size(f))).append("</td></tr>");
        }
      }
      b.append("</table>");
      TelemetryWatcher.respondHtml(ex, watcher.page("Run " + parts[0], b.toString(), false));
      return;
    }
    Path file = parts.length == 2 ? RunIndex.runFile(dir, parts[0], parts[1]) : null;
    if (file == null) {
      TelemetryWatcher.respond(ex, 404, "text/plain", "not found");
      return;
    }
    ex.getResponseHeaders().set("Content-Type", RunIndex.contentType(parts[1]));
    if (parts[1].endsWith(".gz")) {
      ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + parts[0] + "_" + parts[1] + "\"");
    }
    ex.sendResponseHeaders(200, Files.size(file));
    try (OutputStream os = ex.getResponseBody()) {
      Files.copy(file, os);
    }
  }

  // ---------------------------------------------------------------- compare

  private void handleCompare(HttpExchange ex) throws IOException {
    Map<String, String> q = TelemetryWatcher.queryToMap(ex.getRequestURI().getRawQuery());
    Path dir = resultsDir;
    Path a = RunIndex.runDir(dir, q.get("a"));
    Path b = RunIndex.runDir(dir, q.get("b"));
    StringBuilder body = new StringBuilder(watcher.systemInfo()).append("<p>").append(link("/Reports", "all runs"))
        .append("</p>");
    if (a == null || b == null) {
      body.append("<p>Pick two runs on the <a href=\"/Reports\">runs page</a>.</p>");
      respond(ex, body, "Compare runs");
      return;
    }
    ByteArrayOutputStream buf = new ByteArrayOutputStream();
    boolean regressed;
    try (PrintStream out = new PrintStream(buf, true, "UTF-8")) {
      regressed = RunCompare.compareRuns(a, b, RunCompare.DEFAULT_THRESHOLD_PCT, RunCompare.DEFAULT_MIN_MS, out);
    } catch (IOException | RuntimeException e) {
      body.append("<p>Compare failed: ").append(TelemetryWatcher.esc(e.getMessage())).append("</p>");
      respond(ex, body, "Compare runs");
      return;
    }
    body.append("<p>A: ").append(reportLink(a)).append(" &nbsp; B: ").append(reportLink(b)).append("</p>")
        .append(regressed ? "<p style=\"background:#fdd;padding:4px\">&#10007; <b>B regressed</b> against A"
            + " (rows marked REGRESSION)</p>" : "<p>&#10003; <b>No regressions</b> from A to B</p>")
        .append("<pre style=\"font-size:12px\">");
    for (String line : buf.toString("UTF-8").split("\n", -1)) {
      String e = TelemetryWatcher.esc(line);
      body.append(line.contains("REGRESSION") ? "<span style=\"background:#fdd\">" + e + "</span>" : e).append('\n');
    }
    body.append("</pre><p>The same table as <code>java -jar stampede.jar -compare A B</code>.</p>");
    respond(ex, body, "Compare runs");
  }

  private static String reportLink(Path run) {
    String f = run.getFileName().toString();
    return Files.isRegularFile(run.resolve("report.html"))
        ? link("/runs/" + f + "/report.html", f) : link("/runs/" + f + "/", f);
  }

  // ---------------------------------------------------------------- live report

  private void handleLiveReport(HttpExchange ex) throws IOException {
    Path run = currentRun;
    if (run == null || !Files.isDirectory(run)) {
      respond(ex, new StringBuilder(watcher.systemInfo()).append("<p>No run in progress. See the")
          .append(" <a href=\"/Reports\">runs</a>.</p>"), "Report so far");
      return;
    }
    try {
      RunReport.write(run);
    } catch (IOException | RuntimeException e) {
      respond(ex, new StringBuilder(watcher.systemInfo()).append("<p>The report could not be built yet: ")
          .append(TelemetryWatcher.esc(String.valueOf(e.getMessage()))).append("</p>"), "Report so far");
      return;
    }
    ex.getResponseHeaders().set("Location", "/runs/" + run.getFileName() + "/report.html");
    ex.sendResponseHeaders(303, -1);
    ex.close();
  }

  // ---------------------------------------------------------------- helpers

  private void respond(HttpExchange ex, StringBuilder body) throws IOException {
    respond(ex, body, "Run reports");
  }

  private void respond(HttpExchange ex, StringBuilder body, String heading) throws IOException {
    TelemetryWatcher.respondHtml(ex, watcher.page(watcher.getTitle() + " - " + heading, body.toString(), false));
  }

  private static String link(String href, String text) {
    return "<a href=\"" + TelemetryWatcher.esc(href) + "\">" + TelemetryWatcher.esc(text) + "</a>";
  }

  private static String td(String s) {
    return "<td>" + TelemetryWatcher.esc(s) + "</td>";
  }

  private static String tdNum(Long n) {
    return n == null ? "<td></td>" : "<td style=\"text-align:right\">" + String.format(Locale.ROOT, "%,d", n) + "</td>";
  }

  static String duration(Long seconds) {
    if (seconds == null) {
      return "";
    }
    long s = seconds;
    return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60)
        : String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
  }

  private static String size(long bytes) {
    return bytes >= 1 << 20 ? String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0)
        : bytes >= 1024 ? String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0) : bytes + " B";
  }
}
