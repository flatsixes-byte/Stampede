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
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.stressframework.command.CommandProcessor;

/**
 * {@code /Control}: the control port's commands as a web page, run through
 * the same {@link CommandProcessor}, so they behave exactly as from telnet.
 *
 * <p>Two guards, because the control port has no password and this page is
 * on the telemetry web server, which listens on every interface:
 * <ul>
 *   <li>it answers only clients that could use the control port: this
 *       machine, unless {@code cmd-bind-address} opens the port to others;</li>
 *   <li>commands must be POSTed with the page's secret token, so another
 *       web site open in the browser cannot send "shutdown" to localhost.</li>
 * </ul>
 */
final class ControlPage {

  private static final String[] LEVELS = {"OFF", "SEVERE", "WARNING", "INFO", "CONFIG", "FINE", "FINER", "FINEST", "ALL"};

  /** java.util.logging levels with the SLF4J names the libraries log at. */
  private static final String[][] LEVEL_LABELS = {
      {"OFF", "OFF"}, {"SEVERE", "SEVERE (error)"}, {"WARNING", "WARNING (default)"}, {"INFO", "INFO"},
      {"FINE", "FINE (debug)"}, {"FINEST", "FINEST (trace)"}, {"ALL", "ALL"}};

  private static final String DEFAULT_LOGGER = "org.mongodb.driver";

  /** For a JavaScript string in double quotes inside a script element. */
  private static String jsString(String s) {
    return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("<", "\\u003c");
  }

  /** Loggers worth turning up. */
  private static final String[][] LOGGERS = {
      {"org.mongodb.driver", "all of the MongoDB driver"},
      {"org.mongodb.driver.protocol.command", "every command sent to MongoDB, and its reply time (thousands of lines a second under load)"},
      {"org.mongodb.driver.connection", "connections opened and closed"},
      {"org.mongodb.driver.cluster", "servers found, lost, elected"},
      {"org.quartz", "the Quartz scheduler"}};

  private final TelemetryWatcher watcher;
  private final String token;
  private volatile CommandProcessor processor;
  private volatile Supplier<List<String>> testFiles = Collections::emptyList;

  ControlPage(TelemetryWatcher watcher) {
    this.watcher = watcher;
    byte[] b = new byte[16];
    new SecureRandom().nextBytes(b);
    StringBuilder sb = new StringBuilder();
    for (byte x : b) {
      sb.append(String.format("%02x", x));
    }
    this.token = sb.toString();
  }

  void setCommandProcessor(CommandProcessor p) {
    processor = p;
  }

  void setTestFiles(Supplier<List<String>> files) {
    testFiles = files == null ? Collections::emptyList : files;
  }

  void register(HttpServer server) {
    server.createContext("/Control", this::handle);
  }

  /** The last two folders of a path, e.g. "samples/mongodb", for the dropdown's groups. */
  static String shortFolder(String dir) {
    java.nio.file.Path p = java.nio.file.Paths.get(dir);
    int n = p.getNameCount();
    return n >= 2 ? p.subpath(n - 2, n).toString() : dir;
  }

  /** True if {@code client} may use the control page: as it could the control port. */
  boolean allowed(InetAddress client) {
    CommandProcessor p = processor;
    if (p == null || client == null) {
      return false;
    }
    InetAddress bind = p.getBindAddress();
    boolean portIsLocalOnly = bind != null && bind.isLoopbackAddress();
    return !portIsLocalOnly || client.isLoopbackAddress();
  }

  private void handle(HttpExchange ex) throws IOException {
    CommandProcessor p = processor;
    if (p == null) {
      page(ex, 200, "<p>Control is off: this run has no control port (<code>cmd-port</code> is disabled).</p>");
      return;
    }
    if (!allowed(ex.getRemoteAddress().getAddress())) {
      page(ex, 403, "<p>The control page answers only this machine, like the control port. To control a run"
          + " from elsewhere, set <code>cmd-bind-address</code> in the stress config (trusted networks only:"
          + " there is no password).</p>");
      return;
    }
    String result = null;
    String shownLogger = DEFAULT_LOGGER;
    if ("POST".equalsIgnoreCase(ex.getRequestMethod())) {
      Map<String, String> form = TelemetryWatcher.queryToMap(readBody(ex));
      if (!MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8),
          form.getOrDefault("token", "").getBytes(StandardCharsets.UTF_8))) {
        page(ex, 403, "<p>This form is out of date (the run was restarted?). <a href=\"/Control\">Reload the"
            + " control page</a> and try again.</p>");
        return;
      }
      String line;
      try {
        line = commandLine(form);
      } catch (IllegalArgumentException e) {
        line = null;
        result = "<p class=\"err\" style=\"background:#fdd;padding:4px\">" + TelemetryWatcher.esc(e.getMessage()) + "</p>";
      }
      if (line != null) {
        InetAddress client = ex.getRemoteAddress().getAddress();
        String source = "control page " + (client.isLoopbackAddress() ? "localhost" : client.getHostAddress());
        System.out.println(source + ": " + line);
        result = "<h2>" + TelemetryWatcher.esc(line) + "</h2><pre>" + TelemetryWatcher.esc(run(p, line, source)) + "</pre>";
        if ("logging".equals(form.get("action"))) {
          shownLogger = form.get("logger").trim(); // the one just set, at its new level
        }
      }
    }
    page(ex, 200, (result == null ? "" : result) + forms(p, shownLogger));
  }

  private static String readBody(HttpExchange ex) throws IOException {
    try (InputStream in = ex.getRequestBody()) {
      byte[] buf = new byte[65536];
      int n = 0;
      for (int r; n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0; ) {
        n += r;
      }
      return new String(buf, 0, n, StandardCharsets.UTF_8);
    }
  }

  private static String run(CommandProcessor p, String line, String source) {
    StringWriter sw = new StringWriter();
    try (PrintWriter out = new PrintWriter(sw)) {
      p.execute(line, out, source);
    }
    String s = sw.toString().replace("\r", "");
    return s.isEmpty() ? "(done)" : s;
  }

  /** The command line for a submitted form; IllegalArgumentException for bad input. */
  static String commandLine(Map<String, String> f) {
    String action = f.getOrDefault("action", "");
    switch (action) {
      case "minusers": case "maxusers": case "output-interval": case "watcher-refresh":
        return action + " " + number(f.get("n"), action.equals("maxusers") || action.equals("output-interval") ? 1 : 0);
      case "test-start": case "test-add": {
        // a typed path wins over the dropdown
        String path = f.getOrDefault("path", "").trim();
        return "test " + action.substring(5) + " " + word(path.isEmpty() ? f.get("file") : path, "test file");
      }
      case "thread-stop": {
        String n = f.getOrDefault("n", "").trim();
        return "thread stop " + ("all".equals(n) ? "all" : number(n, 0));
      }
      case "logging": {
        String level = f.getOrDefault("level", "");
        if (!java.util.Arrays.asList(LEVELS).contains(level)) {
          throw new IllegalArgumentException("unknown level " + level);
        }
        return "logging " + word(f.get("logger"), "logger name") + " " + level;
      }
      case "shutdown":
        return action;
      default:
        throw new IllegalArgumentException("unknown action " + action);
    }
  }

  private static String number(String s, int min) {
    try {
      int n = Integer.parseInt(s == null ? "" : s.trim());
      if (n >= min) {
        return Integer.toString(n);
      }
    } catch (NumberFormatException e) {
      // below
    }
    throw new IllegalArgumentException("expected a whole number of at least " + min + ", not \"" + s + "\"");
  }

  /** One word: the commands split their arguments on spaces. */
  private static String word(String s, String what) {
    String w = s == null ? "" : s.trim();
    if (w.isEmpty() || w.matches(".*\\s.*")) {
      throw new IllegalArgumentException("the " + what + " must be one word with no spaces");
    }
    return w;
  }

  // ---------------------------------------------------------------- the forms

  private String forms(CommandProcessor p, String shownLogger) {
    StringBuilder b = new StringBuilder();
    b.append("<p>The control port's commands (<code>telnet localhost ").append(p.getPort())
        .append("</code>). Each change is logged as a CONTROL event and marked on the report's charts.</p>");

    b.append("<h2>Status</h2><pre>").append(TelemetryWatcher.esc(run(p, "status", "control page"))).append("</pre>");

    b.append("<h2>Users</h2><table>")
        .append(row("Min users", form("minusers", number("n", watcher.telemetryValue("StressManager.minusers"))
            + submit("Set min users"))))
        .append(row("Max users", form("maxusers", number("n", watcher.telemetryValue("StressManager.maxusers"))
            + submit("Set max users"))))
        .append("</table>");

    b.append("<h2>Tests</h2><table>");
    List<String> suggestions = suggestedTests(testFiles.get());
    // the file names are shown; the full paths are sent
    StringBuilder select = new StringBuilder("<select name=\"file\" aria-label=\"test file\">");
    String folder = null;
    for (String f : suggestions) {
      java.nio.file.Path file = java.nio.file.Paths.get(f);
      String dir = file.getParent() == null ? "" : file.getParent().toString();
      if (!dir.equals(folder)) {
        select.append(folder == null ? "" : "</optgroup>").append("<optgroup label=\"")
            .append(TelemetryWatcher.esc(shortFolder(dir))).append("\">");
        folder = dir;
      }
      select.append("<option value=\"").append(TelemetryWatcher.esc(f)).append("\" title=\"")
          .append(TelemetryWatcher.esc(f)).append("\">").append(TelemetryWatcher.esc(file.getFileName().toString()))
          .append("</option>");
    }
    select.append(folder == null ? "" : "</optgroup>").append("</select>");
    String fileInput = (suggestions.isEmpty() ? "" : select + " or ")
        + "<input name=\"path\" size=\"30\" placeholder=\"type a path\" aria-label=\"other test file\"> ";
    b.append(row("Start one extra user now", form("test-start", fileInput + submit("Start"))))
        .append(row("Add to the rotation", form("test-add", fileInput + submit("Add"))))
        .append("</table>");

    b.append("<h2>Threads</h2><table>")
        .append(row("Stop a thread", form("thread-stop", "<input name=\"n\" size=\"5\" required placeholder=\"3\"> "
            + submit("Stop") + " &nbsp; thread numbers are on <a href=\"/TelemetryList\">Active test threads</a>")))
        .append(row("Stop every thread", confirmForm("thread-stop", "<input type=\"hidden\" name=\"n\" value=\"all\">",
            "Stop all threads", "Stop every running test thread?")))
        .append("</table>");

    // the dropdown shows the logger's current level; the script below keeps it
    // current as another logger is picked or typed
    String current = org.stressframework.util.Logging.effectiveLevel(shownLogger);
    StringBuilder levels = new StringBuilder("<select name=\"level\" id=\"loglevel\" aria-label=\"level\">");
    boolean listed = false;
    for (String[] l : LEVEL_LABELS) {
      listed |= l[0].equals(current);
      levels.append("<option value=\"").append(l[0]).append('"').append(l[0].equals(current) ? " selected" : "")
          .append('>').append(l[1]).append("</option>");
    }
    if (!listed) { // e.g. CONFIG or FINER, set from telnet
      levels.append("<option selected>").append(TelemetryWatcher.esc(current)).append("</option>");
    }
    levels.append("</select>");
    StringBuilder known = new StringBuilder("{");
    org.stressframework.util.Logging.explicitLevels().forEach((name, level) -> known.append(known.length() > 1 ? "," : "")
        .append('"').append(jsString(name)).append("\":\"").append(jsString(level)).append('"'));
    known.append('}');
    String script = "<script>(function(){var known=" + known + ";"
        + "var input=document.getElementById('logname'),select=document.getElementById('loglevel');"
        + "function level(n){for(;;){if(known.hasOwnProperty(n))return known[n];if(n==='')return 'INFO';"
        + "var i=n.lastIndexOf('.');n=i<0?'':n.slice(0,i);}}"
        + "function show(){var l=level(input.value.trim());"
        + "if(![].some.call(select.options,function(o){return o.value===l;})){var o=document.createElement('option');"
        + "o.value=o.textContent=l;select.appendChild(o);}select.value=l;}"
        + "input.addEventListener('input',show);input.addEventListener('change',show);})();</script>";
    StringBuilder loggers = new StringBuilder("<datalist id=\"loggers\">");
    for (String[] l : LOGGERS) {
      loggers.append("<option value=\"").append(l[0]).append("\">").append(TelemetryWatcher.esc(l[1])).append("</option>");
    }
    loggers.append("</datalist>");
    Map<String, String> changed = org.stressframework.util.Logging.changedLevels();
    StringBuilder now = new StringBuilder();
    changed.forEach((name, level) -> now.append(now.length() == 0 ? "" : ", ").append("<code>")
        .append(TelemetryWatcher.esc(name)).append("</code> ").append(TelemetryWatcher.esc(level)));
    b.append("<h2>Logging and output</h2><table>")
        .append(row("Library logging level", loggers + form("logging",
            "<input name=\"logger\" id=\"logname\" size=\"36\" list=\"loggers\" value=\""
            + TelemetryWatcher.esc(shownLogger) + "\" aria-label=\"logger\"> " + levels + " " + submit("Set")) + script
            + "<br><small>The MongoDB driver's and Quartz's logging, printed to the console (and the run's"
            + " console.log); WARNING by default. FINE on a busy run prints thousands of lines a second:"
            + " turn it up briefly, then back to WARNING. "
            + (changed.isEmpty() ? "Nothing changed yet." : "Changed this run: " + now + ".") + "</small>"))
        .append(row("Print every thread's state to the console every", form("output-interval",
            "<input name=\"n\" type=\"number\" min=\"1\" style=\"width:6em\" required placeholder=\"240\"> seconds "
            + submit("Set"))))
        .append(row("Refresh these pages every", form("watcher-refresh", number("n", null) + " seconds " + submit("Set"))))
        .append("</table>");

    b.append("<h2>End the run</h2>")
        .append(confirmForm("shutdown", "", "Shut down the run", "Shut down this run now? Every test stops."));
    return b.toString();
  }

  /**
   * The test files to suggest: the run's own, then every other test file
   * (an XML file whose root is {@code <stresstest>}) in their folders, such
   * as the load, query and CRUD tests next to a MongoDB config's tests.
   * Setup tests are left out: run during the load, one could drop the
   * database the other tests are using.
   */
  static List<String> suggestedTests(List<String> runFiles) {
    java.util.Set<String> out = new java.util.LinkedHashSet<>();
    java.util.Set<java.nio.file.Path> dirs = new java.util.LinkedHashSet<>();
    for (String f : runFiles) {
      java.nio.file.Path p = java.nio.file.Paths.get(org.stressframework.util.PathExpander.expand(f))
          .toAbsolutePath().normalize();
      out.add(p.toString());
      if (p.getParent() != null) {
        dirs.add(p.getParent());
      }
    }
    for (java.nio.file.Path dir : dirs) {
      try (java.util.stream.Stream<java.nio.file.Path> s = java.nio.file.Files.list(dir)) {
        s.filter(x -> x.toString().endsWith(".xml")).filter(ControlPage::isLoadTest).sorted()
            .forEach(x -> out.add(x.toString()));
      } catch (IOException e) {
        // a folder we cannot list: suggest what we have
      }
    }
    return new java.util.ArrayList<>(out);
  }

  /**
   * True for an XML file whose root element is {@code <stresstest>} and
   * which is not a setup test (judged from its first 4 KB).
   */
  private static boolean isLoadTest(java.nio.file.Path file) {
    byte[] head = new byte[4096];
    try (InputStream in = java.nio.file.Files.newInputStream(file)) {
      int n = in.read(head);
      String text = n <= 0 ? "" : new String(head, 0, n, StandardCharsets.UTF_8);
      // skip the prolog and comments: the first element decides
      text = text.replaceAll("(?s)<\\?.*?\\?>|<!--.*?-->", "").trim();
      return text.startsWith("<stresstest") && !text.matches("(?s).*<testtype[^>]*>\\s*SetupTester\\s*</testtype>.*");
    } catch (IOException e) {
      return false;
    }
  }

  private String form(String action, String fields) {
    return "<form method=\"post\" action=\"/Control\" style=\"display:inline\">"
        + "<input type=\"hidden\" name=\"token\" value=\"" + token + "\">"
        + "<input type=\"hidden\" name=\"action\" value=\"" + action + "\">" + fields + "</form>";
  }

  private String confirmForm(String action, String fields, String label, String question) {
    return "<form method=\"post\" action=\"/Control\" style=\"display:inline\" onsubmit=\"return confirm('"
        + TelemetryWatcher.esc(question) + "')\">"
        + "<input type=\"hidden\" name=\"token\" value=\"" + token + "\">"
        + "<input type=\"hidden\" name=\"action\" value=\"" + action + "\">" + fields
        + "<button type=\"submit\" style=\"color:#b3261e\">" + TelemetryWatcher.esc(label) + "</button></form>";
  }

  private static String number(String name, String value) {
    return "<input name=\"" + name + "\" type=\"number\" min=\"0\" style=\"width:6em\" required"
        + (value == null || value.isEmpty() ? "" : " value=\"" + TelemetryWatcher.esc(value) + "\"") + "> ";
  }

  private static String submit(String label) {
    return "<button type=\"submit\">" + TelemetryWatcher.esc(label) + "</button>";
  }

  private static String row(String label, String content) {
    return "<tr><th>" + TelemetryWatcher.esc(label) + "</th><td>" + content + "</td></tr>";
  }

  private void page(HttpExchange ex, int status, String body) throws IOException {
    String html = watcher.page(watcher.getTitle() + " - Control", watcher.systemInfo() + body, false);
    TelemetryWatcher.respond(ex, status, "text/html; charset=utf-8", html);
  }
}
