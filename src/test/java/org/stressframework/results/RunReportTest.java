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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RunReportTest {

  @TempDir
  Path dir;

  @Test
  void buildsASelfContainedReportWithPerWindowPercentiles() throws Exception {
    Files.write(dir.resolve("summary.json"), ("{\"run\": {\"name\": \"demo</script>\", \"started\": \"2026-12-17T10:00:00.000\","
        + " \"ended\": \"2026-12-17T10:00:03.000\"}, \"operations\": []}").getBytes(StandardCharsets.UTF_8));
    try (Writer w = new java.io.OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(dir.resolve("operations.csv.gz"))),
        StandardCharsets.UTF_8)) {
      w.write("time,thread,test,operation,result,service_ms,response_ms,info\n");
      for (int i = 1; i <= 100; i++) {
        w.write("2026-12-17T10:00:00.500,1,t.xml,op,PASS," + i + ".000,,\n");
      }
      w.write("2026-12-17T10:00:02.100,1,t.xml,op,FAIL,7.000,9.000,\"boom, \"\"quoted\"\"\"\n");
      w.write("2026-12-17T10:00:02.200,1,t.xml,op,SKIPPED,,,3 operations skipped\n");
    }
    Files.write(dir.resolve("events.csv"), ("time,event,thread,test,operation,running_ms,detail\n"
        + "2026-12-17T10:00:01.000,STALLED,1,t.xml,op,5000.000,\"over, max\"\n").getBytes(StandardCharsets.UTF_8));

    String html = new String(Files.readAllBytes(RunReport.write(dir)), StandardCharsets.UTF_8);
    assertFalse(html.contains("/*REPORT_DATA*/"), "data filled in");
    assertFalse(html.contains("demo</script>"), "a closing tag in the data must not end the script early");
    assertFalse(html.matches("(?s).*(src|href)=\"https?:.*"), "nothing loaded from outside");

    String json = html.substring(html.indexOf("id=\"report-data\">") + 17, html.indexOf("</script>", html.indexOf("report-data")));
    Map<String, Object> data = Json.parseObject(json);
    assertEquals(1.0, Json.num(data.get("window_sec")));
    assertEquals(3.0, Json.num(data.get("windows")));
    Map<String, Object> op = Json.obj(Json.obj(data.get("series")).get("op"));
    assertEquals(List.of(100.0, 0.0, 1.0), op.get("n"));
    assertEquals(List.of(0.0, 0.0, 1.0), op.get("fail"));
    assertEquals(List.of(0.0, 0.0, 1.0), op.get("skip"));
    List<Object> p99 = Json.list(op.get("p99"));
    assertEquals(99.0, Json.num(p99.get(0)), 0.1);
    assertEquals(null, p99.get(1));
    assertEquals(9.0, Json.num(p99.get(2)), 0.01, "response time used when there is one");
    Map<String, Object> ev = Json.obj(Json.list(data.get("events")).get(0));
    assertEquals(1.0, Json.num(ev.get("t")));
    assertEquals("over, max", ev.get("detail"));
  }

  @Test
  void picksAWiderWindowForALongRun() throws Exception {
    Files.write(dir.resolve("summary.json"), "{\"run\": {\"started\": \"2026-12-17T10:00:00.000\"}}".getBytes(StandardCharsets.UTF_8));
    try (Writer w = new java.io.OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(dir.resolve("operations.csv.gz"))),
        StandardCharsets.UTF_8)) {
      w.write("time,thread,test,operation,result,service_ms,response_ms,info\n");
      w.write("2026-12-17T10:00:00.000,1,t.xml,op,PASS,1.000,,\n");
      w.write("2026-12-17T11:00:00.000,1,t.xml,op,PASS,1.000,,\n");
    }
    RunReport.Timeline t = RunReport.Timeline.read(dir.resolve("operations.csv.gz"), null);
    assertEquals(30, t.windowSec, "an hour in at most 200 windows");
    assertEquals(121, t.windows);
  }

  @Test
  void csvSplitHandlesQuotes() {
    assertEquals(List.of("a", "b, c", "say \"hi\"", ""), Csv.split("a,\"b, c\",\"say \"\"hi\"\"\","));
  }

  @Test
  void jsonReaderReadsWhatStampedeWrites() {
    Map<String, Object> m = Json.parseObject("{\"a\": [1, 2.5, -3e2], \"b\": {\"c\": \"x\\\"y\\u0041\"}, \"d\": true, \"e\": null}");
    assertEquals(List.of(1.0, 2.5, -300.0), m.get("a"));
    assertEquals("x\"yA", Json.obj(m.get("b")).get("c"));
    assertEquals(Boolean.TRUE, m.get("d"));
    assertTrue(m.containsKey("e"));
  }
}
