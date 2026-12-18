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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.stressframework.command.CommandProcessor;

class ControlPageTest {

  private TelemetryWatcher watcher;
  private CommandProcessor processor;
  private final List<String> received = new CopyOnWriteArrayList<>();
  private final HttpClient http = HttpClient.newHttpClient();

  @BeforeEach
  void start() throws Exception {
    processor = new CommandProcessor(0);
    processor.setBindAddress(InetAddress.getLoopbackAddress());
    processor.addHandler((cmd, line, out) -> {
      received.add(line);
      if (cmd.equals("logging")) { // as StressManager does
        org.stressframework.util.Logging.setLevel(CommandProcessor.arg(line, 1),
            java.util.logging.Level.parse(CommandProcessor.arg(line, 2)));
      }
      if (cmd.equals("maxusers")) {
        out.print("maxUsers " + CommandProcessor.arg(line, 1) + "\r\n");
      }
    });
    watcher = new TelemetryWatcher(new TelemetryServer(0));
    watcher.setHttpPort(0);
    watcher.initialize();
  }

  @AfterEach
  void stop() {
    watcher.shutdown();
  }

  private String url(String path) {
    return "http://localhost:" + watcher.getHttpPort() + path;
  }

  private HttpResponse<String> get(String path) throws Exception {
    return http.send(HttpRequest.newBuilder(URI.create(url(path))).build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> post(Map<String, String> form) throws Exception {
    StringBuilder body = new StringBuilder();
    for (Map.Entry<String, String> e : form.entrySet()) {
      body.append(body.length() == 0 ? "" : "&").append(URLEncoder.encode(e.getKey(), "UTF-8")).append('=')
          .append(URLEncoder.encode(e.getValue(), "UTF-8"));
    }
    return http.send(HttpRequest.newBuilder(URI.create(url("/Control")))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private String token() throws Exception {
    Matcher m = Pattern.compile("name=\"token\" value=\"([0-9a-f]+)\"").matcher(get("/Control").body());
    assertTrue(m.find(), "the page carries its token");
    return m.group(1);
  }

  private static Map<String, String> form(String... kv) {
    Map<String, String> m = new HashMap<>();
    for (int i = 0; i < kv.length; i += 2) {
      m.put(kv[i], kv[i + 1]);
    }
    return m;
  }

  @Test
  void isOffWithoutAControlPort() throws Exception {
    assertTrue(get("/Control").body().contains("Control is off"));
  }

  @Test
  void runsCommandsThroughTheControlPort() throws Exception {
    watcher.setCommandProcessor(processor);
    String page = get("/Control").body();
    assertTrue(page.contains("Set max users") && page.contains("Shut down the run"), "the forms");
    assertTrue(received.contains("status"), "the page shows the status");

    HttpResponse<String> r = post(form("token", token(), "action", "maxusers", "n", "7"));
    assertEquals(200, r.statusCode());
    assertTrue(received.contains("maxusers 7"), received.toString());
    assertTrue(r.body().contains("maxUsers 7"), "the command's answer is shown");

    post(form("token", token(), "action", "thread-stop", "n", "all"));
    assertTrue(received.contains("thread stop all"));
  }

  @Test
  void theLoggingFormShowsTheLevelNow() throws Exception {
    watcher.setCommandProcessor(processor);
    String page = post(form("token", token(), "action", "logging", "logger", "org.example.page", "level", "FINE")).body();
    assertTrue(page.contains("value=\"org.example.page\""), "the logger just set stays in the box");
    assertTrue(page.contains("<option value=\"FINE\" selected>"), "at its new level, not the default");
    assertTrue(page.contains("\"org.example.page\":\"FINE\""), "and the script knows it, for other loggers typed");

    page = post(form("token", token(), "action", "logging", "logger", "org.example.page", "level", "WARNING")).body();
    assertTrue(page.contains("<option value=\"WARNING\" selected>"), page);
  }

  @Test
  void refusesCommandsWithoutThePagesToken() throws Exception {
    watcher.setCommandProcessor(processor);
    HttpResponse<String> r = post(form("action", "shutdown"));
    assertEquals(403, r.statusCode());
    assertEquals(403, post(form("token", "0123", "action", "shutdown")).statusCode());
    assertFalse(received.contains("shutdown"), "another web site cannot shut the run down");
  }

  @Test
  void answersOnlyWhoCouldUseTheControlPort() throws Exception {
    ControlPage page = new ControlPage(watcher);
    page.setCommandProcessor(processor); // bound to localhost
    InetAddress other = InetAddress.getByName("10.1.2.3");
    assertTrue(page.allowed(InetAddress.getLoopbackAddress()));
    assertFalse(page.allowed(other), "the control port answers only this machine, so does the page");
    processor.setBindAddress(InetAddress.getByName("0.0.0.0"));
    assertTrue(page.allowed(other), "opened to the network with cmd-bind-address");
  }

  @Test
  void suggestsEveryTestFileInTheRunsTestFolders() {
    String folder = java.nio.file.Paths.get("config/samples/mongodb").toAbsolutePath().normalize().toString();
    List<String> s = ControlPage.suggestedTests(java.util.Collections.singletonList("config/samples/mongodb/crud-mix.xml"));
    assertEquals(folder + "/crud-mix.xml", s.get(0), "the run's own first");
    assertTrue(s.contains(folder + "/load-test.xml") && s.contains(folder + "/query-test.xml")
        && s.contains(folder + "/crud-lifecycle.xml"), s.toString());
    assertFalse(s.stream().anyMatch(f -> f.endsWith("-config.xml") || f.endsWith("connectInfo.xml")),
        "stress configs and connection files are not tests: " + s);
    assertFalse(s.contains(folder + "/setup.xml") || s.contains(folder + "/search-setup.xml"),
        "setup tests could drop the database mid-run: " + s);
  }

  @Test
  void buildsOneCommandLinePerForm() {
    assertEquals("minusers 3", ControlPage.commandLine(form("action", "minusers", "n", "3")));
    assertEquals("test start /t/a.xml", ControlPage.commandLine(form("action", "test-start", "file", " /t/a.xml ")));
    assertEquals("test add /t/a.xml", ControlPage.commandLine(form("action", "test-add", "file", "/t/a.xml")));
    assertEquals("test add /t/typed.xml", ControlPage.commandLine(form("action", "test-add", "file", "/t/a.xml",
        "path", "/t/typed.xml")), "a typed path wins over the dropdown");
    assertEquals("samples/mongodb", ControlPage.shortFolder("/home/x/config/samples/mongodb"));
    assertEquals("thread stop 4", ControlPage.commandLine(form("action", "thread-stop", "n", "4")));
    assertEquals("logging org.x FINE", ControlPage.commandLine(form("action", "logging", "logger", "org.x", "level", "FINE")));
    assertEquals("shutdown", ControlPage.commandLine(form("action", "shutdown")));
    assertThrows(IllegalArgumentException.class, () -> ControlPage.commandLine(form("action", "maxusers", "n", "0")));
    assertThrows(IllegalArgumentException.class, () -> ControlPage.commandLine(form("action", "minusers", "n", "x")));
    assertThrows(IllegalArgumentException.class, () -> ControlPage.commandLine(form("action", "test-add", "file", "a b.xml")));
    assertThrows(IllegalArgumentException.class, () -> ControlPage.commandLine(form("action", "logging", "logger", "x",
        "level", "LOUD")));
    assertThrows(IllegalArgumentException.class, () -> ControlPage.commandLine(form("action", "command", "line",
        "shutdown")), "no free-form commands");
    assertThrows(IllegalArgumentException.class, () -> ControlPage.commandLine(form("action", "set_property",
        "name", "a", "value", "b")), "properties are not on the page");
    assertThrows(IllegalArgumentException.class, () -> ControlPage.commandLine(form("action", "help")),
        "nor help, stats or testtypes");
    assertThrows(IllegalArgumentException.class, () -> ControlPage.commandLine(form("action", "rm")));
  }
}
