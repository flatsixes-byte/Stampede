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

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.UnsupportedEncodingException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentSkipListMap;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.stressframework.command.CommandHandler;
import org.stressframework.command.CommandProcessor;
import org.stressframework.util.TimeUtils;

/**
 * A small HTTP dashboard over telemetry data.
 *
 * <p>Pages:
 * <ul>
 *   <li>{@code /} - index</li>
 *   <li>{@code /StressManager} - the {@code StressManager.*} keys</li>
 *   <li>{@code /TelemetryList} - one row per test thread ({@code testthread.<id>.<field>})</li>
 *   <li>{@code /Telemetry} - every key, optionally filtered with {@code ?prefix=}</li>
 *   <li>{@code /TelemetryItem?item=key} - a single value as text/plain</li>
 *   <li>{@code /telemetry.json} - every key as JSON, for scripts and graphs</li>
 * </ul>
 *
 * <p>The watcher either observes an in-process {@link TelemetryServer}
 * directly or connects to a remote one through a {@link TelemetryReader}.
 */
public class TelemetryWatcher implements TelemetryObserver, CommandHandler {

  public static final int DEFAULT_PORT = 26669;
  public static final int DEFAULT_REFRESH_SECONDS = 30;

  private final Map<String, String> telemetryData = new ConcurrentSkipListMap<>();
  private final TelemetryServer localServer;
  private final String telemetryHost;
  private final int telemetryPort;
  private TelemetryReader reader;
  private HttpServer httpServer;
  private int httpPort = DEFAULT_PORT;
  private volatile int refreshSeconds = DEFAULT_REFRESH_SECONDS;
  private String title = "Stampede";
  private String localHostName = "localhost";
  private boolean initialized = false;
  private final ControlPage control = new ControlPage(this);
  private final ReportPages reports = new ReportPages(this,
      java.nio.file.Paths.get(org.stressframework.results.RunResults.defaultResultsDir()));

  /** Watches a telemetry server running in this JVM. */
  public TelemetryWatcher(TelemetryServer server) {
    this.localServer = server;
    this.telemetryHost = null;
    this.telemetryPort = server.getPort();
  }

  /** Watches a remote telemetry server. */
  public TelemetryWatcher(String host, int port) {
    this.localServer = null;
    this.telemetryHost = host;
    this.telemetryPort = port;
  }

  public void setHttpPort(int port) {
    if (!initialized) {
      this.httpPort = port;
    }
  }

  public int getHttpPort() {
    return httpServer != null ? httpServer.getAddress().getPort() : httpPort;
  }

  public void setRefreshSeconds(int seconds) {
    this.refreshSeconds = seconds;
  }

  public void setTitle(String title) {
    this.title = title;
  }

  String getTitle() {
    return title;
  }

  /** Turns on the Control page: the control port's commands, run through {@code processor}. */
  public void setCommandProcessor(org.stressframework.command.CommandProcessor processor) {
    control.setCommandProcessor(processor);
  }

  /** The test files offered on the Control page. */
  public void setTestFiles(java.util.function.Supplier<List<String>> files) {
    control.setTestFiles(files);
  }

  /** The current value of a telemetry key, or "". */
  String telemetryValue(String key) {
    return telemetryData.getOrDefault(key, "");
  }

  /** Where the run folders listed on the Reports page are. */
  public void setResultsDir(java.nio.file.Path dir) {
    reports.setResultsDir(dir);
  }

  /** This run's folder, for the Reports page's "report so far". */
  public void setCurrentRun(java.nio.file.Path run) {
    reports.setCurrentRun(run);
  }

  public synchronized void initialize() throws IOException {
    if (initialized) {
      return;
    }
    try {
      localHostName = InetAddress.getLocalHost().getHostName();
    } catch (IOException e) {
      localHostName = "localhost";
    }

    if (localServer != null) {
      telemetryData.putAll(localServer.snapshot());
      localServer.addLocalObserver(this);
    } else {
      reader = new TelemetryReader(telemetryHost, telemetryPort);
      reader.setReconnectIntervalMillis(10_000L);
      reader.addTelemetryObserver(this);
      try {
        reader.initialize();
      } catch (IOException e) {
        // still serve the pages (the run reports need no run); the reader keeps trying
        System.out.println("no telemetry server at " + telemetryHost + ":" + telemetryPort
            + " yet; retrying every 10 s");
      }
      reader.start();
    }

    httpServer = HttpServer.create(new InetSocketAddress(httpPort), 0);
    httpServer.createContext("/", this::handleIndex);
    httpServer.createContext("/StressManager", ex -> respondHtml(ex, prefixPage("StressManager", "StressManager.")));
    httpServer.createContext("/TelemetryList", ex -> respondHtml(ex, threadPage()));
    httpServer.createContext("/Telemetry", ex -> {
      String prefix = queryToMap(ex.getRequestURI().getRawQuery()).getOrDefault("prefix", "");
      respondHtml(ex, prefixPage("Telemetry" + (prefix.isEmpty() ? "" : " - " + prefix), prefix));
    });
    httpServer.createContext("/Stats", ex -> respondHtml(ex, page(title + " - Response times",
        statsTable(telemetryData), true)));
    httpServer.createContext("/TelemetryItem", this::handleItem);
    httpServer.createContext("/telemetry.json", this::handleJson);
    httpServer.createContext("/metrics", ex -> respond(ex, 200, PrometheusExport.CONTENT_TYPE,
        PrometheusExport.render(telemetryData)));
    reports.register(httpServer);
    control.register(httpServer);
    httpServer.start();
    initialized = true;
    System.out.println("TelemetryWatcher HTTP server running on port " + getHttpPort());
  }

  public void shutdown() {
    if (localServer != null) {
      localServer.removeLocalObserver(this);
    }
    if (reader != null) {
      reader.shutdown();
    }
    if (httpServer != null) {
      httpServer.stop(1);
    }
  }

  @Override
  public void telemetryEvent(String key, String value) {
    telemetryData.put(key, value);
  }

  @Override
  public void handleCmd(String cmd, String line, PrintWriter out) {
    if (cmd.equals("ports")) {
      out.print("TelemetryWatcher " + getHttpPort() + "\r\n");
    } else if (cmd.equals("help")) {
      out.print("TelemetryWatcher:\r\nwatcher-refresh <secs>\r\n");
    } else if (cmd.equals("watcher-refresh")) {
      String secs = CommandProcessor.arg(line, 1);
      if (secs != null) {
        refreshSeconds = Integer.parseInt(secs);
      }
      out.print("watcher refresh " + refreshSeconds + "\r\n");
    }
  }

  // ---------------------------------------------------------------- pages

  private void handleIndex(HttpExchange ex) throws IOException {
    if (!"/".equals(ex.getRequestURI().getPath())) {
      respond(ex, 404, "text/plain", "not found");
      return;
    }
    StringBuilder body = new StringBuilder();
    body.append("<ul>")
        .append("<li><a href=\"/Stats\">Response times and throughput</a> (live)</li>")
        .append("<li><a href=\"/TelemetryList\">Active test threads</a></li>")
        .append("<li><a href=\"/StressManager\">Stress manager state</a></li>")
        .append("<li><a href=\"/Telemetry\">All telemetry</a></li>")
        .append("<li><a href=\"/telemetry.json\">All telemetry (JSON)</a></li>")
        .append("<li><a href=\"/Reports\">Run reports</a>: this run and earlier ones, their reports, and"
            + " comparisons</li>")
        .append("<li><a href=\"/Control\">Control the run</a>: users, tests, threads, logging, shutdown"
            + " (the control port's commands)</li>")
        .append("</ul>");
    respondHtml(ex, page(title + " Telemetry Watcher", body.toString(), false));
  }

  private String prefixPage(String heading, String prefix) {
    StringBuilder body = new StringBuilder();
    body.append(systemInfo());
    body.append("<table><tr><th>Name</th><th>Value</th></tr>");
    for (Map.Entry<String, String> e : telemetryData.entrySet()) {
      if (e.getKey().startsWith(prefix)) {
        body.append("<tr><td>").append(esc(e.getKey())).append("</td><td>")
            .append(esc(e.getValue())).append("</td></tr>");
      }
    }
    body.append("</table>");
    return page(title + " - " + heading, body.toString(), true);
  }

  private String threadPage() {
    // testthread.<id>.<field> -> row per id, column per field
    Map<String, Map<String, String>> rows = new TreeMap<>(TelemetryWatcher::compareIds);
    Set<String> columns = new LinkedHashSet<>();
    columns.add("testname");
    columns.add("testfile");
    columns.add("counter");
    columns.add("starttime");
    for (Map.Entry<String, String> e : telemetryData.entrySet()) {
      String key = e.getKey();
      if (!key.startsWith("testthread.")) {
        continue;
      }
      String rest = key.substring("testthread.".length());
      int dot = rest.indexOf('.');
      if (dot <= 0) {
        continue;
      }
      String id = rest.substring(0, dot);
      String field = rest.substring(dot + 1);
      columns.add(field);
      rows.computeIfAbsent(id, k -> new HashMap<>()).put(field, e.getValue());
    }

    StringBuilder body = new StringBuilder();
    body.append(systemInfo());
    body.append("<p><a href=\"/Control\"><b>Control the run</b></a>: change the users, start or stop tests and"
        + " threads, shut down.</p>");
    body.append("<table><tr><th>Thread</th>");
    for (String c : columns) {
      body.append("<th>").append(esc(c)).append("</th>");
    }
    body.append("</tr>");
    for (Map.Entry<String, Map<String, String>> row : rows.entrySet()) {
      body.append("<tr><td>").append(esc(threadLabel(row.getKey(), row.getValue().get("testname")))).append("</td>");
      for (String c : columns) {
        body.append(cell(c, row.getValue().getOrDefault(c, "")));
      }
      body.append("</tr>");
    }
    body.append("</table>");
    body.append("<p>Negative thread numbers (-1, -2, ...) are the setup tests. They run first, in order,"
        + " and are finished before the users (0, 1, ...) start.</p>");
    body.append(abandonedTable(telemetryData));
    return page(title + " - Thread Status", body.toString(), true);
  }

  /** A table cell; a test file shows its name, with the full path on hover. */
  static String cell(String column, String value) {
    if ("testfile".equals(column) && !value.isEmpty()) {
      String name = value.substring(Math.max(value.lastIndexOf('/'), value.lastIndexOf('\\')) + 1);
      return "<td title=\"" + esc(value) + "\">" + esc(name) + "</td>";
    }
    return "<td>" + esc(value) + "</td>";
  }

  private static final String[][] ABANDONED_COLUMNS = {
      {"thread", "thread"}, {"test", "test"}, {"testfile", "test file"}, {"operation", "operation"},
      {"started", "started"}, {"abandoned", "abandoned"}, {"running_for", "running for"},
      {"finished", "finished"}, {"status", "status"}};

  /**
   * One row per thread the stall watchdog abandoned, from the
   * {@code abandoned.<n>.<field>} telemetry; empty when there are none.
   * Kept apart from the thread table, whose rows the replacement threads reuse.
   */
  static String abandonedTable(Map<String, String> data) {
    Map<String, Map<String, String>> rows = new TreeMap<>(TelemetryWatcher::compareIds);
    for (Map.Entry<String, String> e : data.entrySet()) {
      String key = e.getKey();
      if (!key.startsWith("abandoned.")) {
        continue;
      }
      String rest = key.substring("abandoned.".length());
      int dot = rest.indexOf('.');
      if (dot > 0) {
        rows.computeIfAbsent(rest.substring(0, dot), k -> new HashMap<>()).put(rest.substring(dot + 1), e.getValue());
      }
    }
    if (rows.isEmpty()) {
      return "";
    }
    StringBuilder sb = new StringBuilder("<h2>Abandoned threads</h2><table><tr><th>#</th>");
    for (String[] c : ABANDONED_COLUMNS) {
      sb.append("<th>").append(c[1]).append("</th>");
    }
    sb.append("</tr>");
    for (Map.Entry<String, Map<String, String>> row : rows.entrySet()) {
      boolean stuck = "still stuck".equals(row.getValue().get("status"));
      sb.append("<tr").append(stuck ? " style=\"background:#fdd\"" : "").append("><td>")
          .append(esc(row.getKey())).append("</td>");
      for (String[] c : ABANDONED_COLUMNS) {
        sb.append(cell(c[0], row.getValue().getOrDefault(c[0], "")));
      }
      sb.append("</tr>");
    }
    return sb.append("</table><p>Threads stuck past <code>max-time</code> + <code>abandon-after</code>."
        + " Each was logged as a failure and replaced; an abandoned thread holds its memory until"
        + " its call returns (recovered).</p>").toString();
  }

  String systemInfo() {
    return "<p><strong>host:</strong> " + esc(localHostName)
        + " &nbsp; <strong>time:</strong> " + esc(LocalDateTime.now().format(TimeUtils.ISO_MILLIS))
        + " &nbsp; <a href=\"/\">index</a> &nbsp; <a href=\"/Reports\">run reports</a>"
        + " &nbsp; <a href=\"/Control\">control</a></p>";
  }

  private void handleItem(HttpExchange ex) throws IOException {
    String item = queryToMap(ex.getRequestURI().getRawQuery()).get("item");
    String body;
    if (item == null) {
      body = "no item provided";
    } else if (item.equalsIgnoreCase("current_time")) {
      body = new java.util.Date().toString();
    } else if (item.equalsIgnoreCase("current_datetime")) {
      body = LocalDateTime.now().format(TimeUtils.ISO_MILLIS);
    } else {
      String v = telemetryData.get(item);
      body = v != null ? v : "unknown " + item;
    }
    ex.getResponseHeaders().set("TelemetryItem", body);
    respond(ex, 200, "text/plain; charset=utf-8", body);
  }

  private void handleJson(HttpExchange ex) throws IOException {
    StringBuilder json = new StringBuilder("{");
    boolean first = true;
    for (Map.Entry<String, String> e : telemetryData.entrySet()) {
      if (!first) {
        json.append(',');
      }
      first = false;
      json.append('"').append(jsonEsc(e.getKey())).append("\":\"").append(jsonEsc(e.getValue())).append('"');
    }
    json.append('}');
    respond(ex, 200, "application/json", json.toString());
  }

  private static final String[][] STATS_COLUMNS = {
      {"count", "count"}, {"failures", "failures"}, {"p50_ms", "p50 ms"}, {"p95_ms", "p95 ms"},
      {"p99_ms", "p99 ms"}, {"p999_ms", "p99.9 ms"}, {"max_ms", "max ms"}, {"mean_ms", "mean ms"},
      {"throughput_per_sec", "per sec"}};

  /** Shown when any operation is rate-paced: its service times, next to its response times. */
  private static final String[][] SERVICE_COLUMNS = {
      {"svc_p50_ms", "service p50"}, {"svc_p99_ms", "service p99"}, {"svc_max_ms", "service max"}};

  /** Shown when any operation fell behind its schedule and skipped operations (max-backlog). */
  private static final String[] SKIPPED_COLUMN = {"skipped", "skipped"};

  /**
   * One row per operation from the {@code stats.<operation>.<metric>} telemetry
   * the stress manager publishes every stats interval. Operation names may
   * contain dots (mongo-crud.create), so the metric is what follows the last one.
   */
  static String statsTable(Map<String, String> data) {
    Map<String, Map<String, String>> rows = new java.util.TreeMap<>();
    for (Map.Entry<String, String> e : data.entrySet()) {
      String key = e.getKey();
      int dot = key.lastIndexOf('.');
      if (key.startsWith("stats.") && dot > "stats.".length()) {
        rows.computeIfAbsent(key.substring("stats.".length(), dot), k -> new java.util.HashMap<>())
            .put(key.substring(dot + 1), e.getValue());
      }
    }
    StringBuilder sb = new StringBuilder();
    String running = data.get("StressManager.current_running");
    if (running != null) {
      sb.append("<p>Tests running now: <b>").append(esc(running)).append("</b></p>");
    }
    String stalled = data.get("StressManager.stalled");
    if (stalled != null) {
      sb.append("<p style=\"background:#fdd;padding:4px\">Stalled operations: <b>").append(esc(stalled))
          .append("</b> &nbsp; abandoned threads: <b>").append(esc(data.getOrDefault("StressManager.abandoned", "0")))
          .append("</b> (still stuck: ").append(esc(data.getOrDefault("StressManager.abandoned_now", "0")))
          .append(") &nbsp; recovered: <b>").append(esc(data.getOrDefault("StressManager.recovered", "0")))
          .append("</b></p>");
    }
    if (rows.isEmpty()) {
      return sb.append("<p>No results yet: they appear after the first stats interval.</p>").toString();
    }
    boolean paced = false;
    boolean skipped = false;
    for (Map<String, String> row : rows.values()) {
      paced |= row.containsKey("paced");
      skipped |= row.containsKey("skipped");
    }
    List<String[]> columns = new ArrayList<>(Arrays.asList(STATS_COLUMNS));
    if (skipped) {
      columns.add(2, SKIPPED_COLUMN);
    }
    if (paced) {
      columns.addAll(Arrays.asList(SERVICE_COLUMNS));
    }
    sb.append("<table><tr><th>operation</th>");
    for (String[] c : columns) {
      sb.append("<th>").append(c[1]).append("</th>");
    }
    sb.append("</tr>");
    for (Map.Entry<String, Map<String, String>> row : rows.entrySet()) {
      boolean step = row.getKey().contains(".");
      boolean failing = !"0".equals(row.getValue().getOrDefault("failures", "0"));
      String mark = row.getValue().containsKey("paced") ? " (rate)" : "";
      sb.append("<tr").append(failing ? " style=\"background:#fdd\"" : "").append("><td>")
          .append(step ? "&nbsp;&nbsp;&nbsp;" + esc(row.getKey()) : "<b>" + esc(row.getKey()) + "</b>")
          .append(mark).append("</td>");
      for (String[] c : columns) {
        sb.append("<td style=\"text-align:right\">").append(esc(row.getValue().getOrDefault(c[0], ""))).append("</td>");
      }
      sb.append("</tr>");
    }
    sb.append("</table><p>Times are in milliseconds, cumulative since the run started.");
    if (paced) {
      sb.append(" For operations marked <b>(rate)</b>, p50 to max are response times, measured from when each"
          + " operation was scheduled to start, so time spent waiting behind a stall is included; the"
          + " <b>service</b> columns are the call alone. A big gap between the two means the system stalled.");
    }
    if (skipped) {
      sb.append(" <b>skipped</b> counts scheduled operations never sent because a thread fell more than"
          + " <code>max-backlog</code> behind; their wait is not in the response times.");
    }
    return sb.append("</p>").toString();
  }

  // ---------------------------------------------------------------- helpers

  String page(String heading, String body, boolean autoRefresh) {
    StringBuilder sb = new StringBuilder("<!DOCTYPE html><html><head><meta charset=\"utf-8\">");
    if (autoRefresh && refreshSeconds > 0) {
      sb.append("<meta http-equiv=\"refresh\" content=\"").append(refreshSeconds).append("\">");
    }
    sb.append("<title>").append(esc(heading)).append("</title>")
        .append("<style>body{font-family:sans-serif;margin:2em}table{border-collapse:collapse}")
        .append("td,th{border:1px solid #ccc;padding:4px 10px;text-align:left}th{background:#eee}</style>")
        .append("</head><body><h1>").append(esc(heading)).append("</h1>")
        .append(body).append("</body></html>");
    return sb.toString();
  }

  static void respondHtml(HttpExchange ex, String html) throws IOException {
    respond(ex, 200, "text/html; charset=utf-8", html);
  }

  static void respond(HttpExchange ex, int status, String contentType, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    ex.getResponseHeaders().set("Content-Type", contentType);
    ex.sendResponseHeaders(status, bytes.length);
    try (OutputStream os = ex.getResponseBody()) {
      os.write(bytes);
    }
  }

  /** "Thread n" while running; "Finished setup n" or "Finished user n" once complete. */
  static String threadLabel(String id, String status) {
    if ("Finished".equals(status)) {
      try {
        int n = Integer.parseInt(id);
        return n < 0 ? "Finished setup " + (-n) : "Finished user " + n;
      } catch (NumberFormatException e) {
        return "Finished " + id;
      }
    }
    return "Thread " + id;
  }

  private static int compareIds(String a, String b) {
    try {
      return Integer.compare(Integer.parseInt(a), Integer.parseInt(b));
    } catch (NumberFormatException e) {
      return a.compareTo(b);
    }
  }

  static String esc(String s) {
    if (s == null) {
      return "";
    }
    StringBuilder sb = new StringBuilder(s.length());
    for (char c : s.toCharArray()) {
      switch (c) {
        case '<': sb.append("&lt;"); break;
        case '>': sb.append("&gt;"); break;
        case '&': sb.append("&amp;"); break;
        case '"': sb.append("&quot;"); break;
        case '\'': sb.append("&#39;"); break;
        default: sb.append(c);
      }
    }
    return sb.toString();
  }

  static String jsonEsc(String s) {
    if (s == null) {
      return "";
    }
    StringBuilder sb = new StringBuilder();
    for (char c : s.toCharArray()) {
      if (c == '"' || c == '\\') {
        sb.append('\\').append(c);
      } else if (c < 0x20) {
        sb.append(String.format("\\u%04x", (int) c));
      } else {
        sb.append(c);
      }
    }
    return sb.toString();
  }

  public static Map<String, String> queryToMap(String query) {
    Map<String, String> result = new HashMap<>();
    if (query == null || query.isEmpty()) {
      return result;
    }
    for (String param : query.split("&")) {
      String[] pair = param.split("=", 2);
      try {
        String k = URLDecoder.decode(pair[0], "UTF-8");
        String v = pair.length > 1 ? URLDecoder.decode(pair[1], "UTF-8") : "";
        result.put(k, v);
      } catch (UnsupportedEncodingException e) {
        throw new IllegalStateException(e);
      }
    }
    return result;
  }

  /** Stand-alone watcher. usage: TelemetryWatcher [telemetryHost] [telemetryPort] [httpPort] [resultsDir] */
  public static void main(String[] args) throws Exception {
    String host = args.length > 0 ? args[0] : "localhost";
    int port = args.length > 1 ? Integer.parseInt(args[1]) : TelemetryServer.DEFAULT_PORT;
    TelemetryWatcher watcher = new TelemetryWatcher(host, port);
    if (args.length > 2) {
      watcher.setHttpPort(Integer.parseInt(args[2]));
    }
    if (args.length > 3) {
      watcher.setResultsDir(java.nio.file.Paths.get(args[3]));
    }
    watcher.initialize();
    Thread.currentThread().join();
  }
}
