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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReportPagesTest {

  @TempDir
  Path dir;

  private TelemetryWatcher watcher;
  private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

  private static final String OLD = "2026-12-17_10-00-00_cfg";
  private static final String NEW = "2026-12-17_11-00-00_cfg";

  private Path run(String folder, String ops, String extra) throws Exception {
    Path d = Files.createDirectories(dir.resolve(folder));
    Files.write(d.resolve("summary.json"), ("{\"run\": {\"name\": \"cfg\", \"started\": \"2026-12-17T10:00:00.000\","
        + " \"ended\": \"2026-12-17T10:02:05.000\"}" + extra + ", \"operations\": [" + ops + "]}")
        .getBytes(StandardCharsets.UTF_8));
    return d;
  }

  private static String op(String name, long count, long failures, double p99) {
    return "{\"operation\":\"" + name + "\",\"count\":" + count + ",\"failures\":" + failures + ",\"p50_ms\":1,"
        + "\"p99_ms\":" + p99 + ",\"p999_ms\":" + p99 + ",\"throughput_per_sec\":100}";
  }

  @BeforeEach
  void start() throws Exception {
    run(OLD, op("mix", 20000, 0, 5) + "," + op("mix.read", 15000, 0, 1), ", \"slo_passed\": true");
    Path latest = run(NEW, op("mix", 20000, 7, 9), ", \"slo_passed\": false, \"stalls\": {\"stalled\": \"2\"}");
    Files.write(latest.resolve("report.html"), "<html>the report</html>".getBytes(StandardCharsets.UTF_8));
    Files.createDirectories(dir.resolve("not-a-run"));
    Files.write(dir.resolve("secret.txt"), "secret".getBytes(StandardCharsets.UTF_8));

    watcher = new TelemetryWatcher(new TelemetryServer(0));
    watcher.setHttpPort(0);
    watcher.setResultsDir(dir);
    watcher.initialize();
  }

  @AfterEach
  void stop() {
    watcher.shutdown();
  }

  private HttpResponse<String> get(String path) throws Exception {
    return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + watcher.getHttpPort() + path)).build(),
        HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void listsRunsNewestFirstWithTheirFigures() throws Exception {
    String page = get("/Reports").body();
    assertTrue(page.indexOf(NEW) < page.indexOf(OLD), "newest first");
    assertFalse(page.contains("not-a-run"));
    assertTrue(page.contains("2:05"), "duration");
    assertTrue(page.contains(">20,000<"), "whole operations only, not the CRUD steps inside them");
    assertTrue(page.contains("&#10007; failed") && page.contains("&#10003; passed"), "SLO results");
    assertTrue(page.contains("/runs/" + NEW + "/report.html"), "a link to the report");
    assertFalse(page.contains("/runs/" + OLD + "/report.html"), "no link where there is no report");
    assertTrue(page.contains("name=\"a\" value=\"" + OLD + "\" checked"), "baseline: the run before");
    assertTrue(get("/").body().contains("/Reports"), "linked from the index");
  }

  @Test
  void servesOnlyTheFilesOfRunFolders() throws Exception {
    HttpResponse<String> report = get("/runs/" + NEW + "/report.html");
    assertEquals(200, report.statusCode());
    assertEquals("<html>the report</html>", report.body());
    assertTrue(report.headers().firstValue("Content-Type").orElse("").startsWith("text/html"));
    assertTrue(get("/runs/" + NEW + "/").body().contains("summary.json"));
    assertEquals(404, get("/runs/" + NEW + "/secret.txt").statusCode());
    assertEquals(404, get("/runs/" + NEW + "/../secret.txt").statusCode());
    assertEquals(404, get("/runs/..%2Fsecret.txt/x").statusCode());
    assertEquals(404, get("/runs/not-a-run/summary.json").statusCode());
  }

  @Test
  void comparesTwoRuns() throws Exception {
    String page = get("/Compare?a=" + OLD + "&b=" + NEW).body();
    assertTrue(page.contains("B regressed"), page);
    assertTrue(page.contains("REGRESSION: p99, p99.9<"), "7 failures in 20,000 is under the error threshold: " + page);
    assertTrue(get("/Compare?a=" + OLD + "&b=../x").body().contains("Pick two runs"));
  }

  @Test
  void theLiveReportIsBuiltFromTheCurrentRun() throws Exception {
    assertTrue(get("/LiveReport").body().contains("No run in progress"));
    watcher.setCurrentRun(dir.resolve(OLD));
    HttpResponse<String> r = get("/LiveReport");
    assertEquals(303, r.statusCode());
    assertEquals("/runs/" + OLD + "/report.html", r.headers().firstValue("Location").orElse(""));
    assertTrue(Files.readString(dir.resolve(OLD).resolve("report.html")).contains("report-data"));
    assertTrue(get("/Reports").body().contains("report so far"));
  }
}
