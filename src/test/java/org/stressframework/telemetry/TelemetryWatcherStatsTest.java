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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class TelemetryWatcherStatsTest {

  @Test
  void oneRowPerOperationIncludingDottedStepNames() {
    Map<String, String> data = new TreeMap<>();
    data.put("StressManager.current_running", "7");
    data.put("stats.mongo-crud.count", "900");
    data.put("stats.mongo-crud.failures", "0");
    data.put("stats.mongo-crud.p99_ms", "2179");
    data.put("stats.mongo-crud.create.count", "900");
    data.put("stats.mongo-crud.create.failures", "3");
    data.put("stats.mongo-crud.create.p50_ms", "85");
    data.put("other.value", "x");
    String html = TelemetryWatcher.statsTable(data);
    assertTrue(html.contains("Tests running now: <b>7</b>"), html);
    assertTrue(html.contains("<b>mongo-crud</b>"), html);
    assertTrue(html.contains("&nbsp;mongo-crud.create</td>"), html);
    assertTrue(html.contains(">2179<"), html);
    assertTrue(html.contains("background:#fdd"), "failing step highlighted: " + html);
    assertTrue(!html.contains("other"), html);
  }

  @Test
  void showsResponseTimesAndStallsWhenPresent() {
    Map<String, String> data = new TreeMap<>();
    data.put("stats.http.count", "10");
    data.put("stats.http.failures", "1");
    data.put("stats.http.p99_ms", "2900");
    data.put("stats.http.p999_ms", "3100");
    data.put("stats.http.paced", "true");
    data.put("stats.http.svc_p99_ms", "40.2");
    data.put("stats.http.skipped", "12");
    data.put("StressManager.stalled", "3");
    data.put("StressManager.abandoned", "1");
    data.put("StressManager.abandoned_now", "1");
    String html = TelemetryWatcher.statsTable(data);
    assertTrue(html.contains("<b>http</b> (rate)"), "rate-paced rows are marked: " + html);
    assertTrue(html.contains("service p99"), html);
    assertTrue(html.contains(">2900<") && html.contains(">40.2<"), html);
    assertTrue(html.contains("p99.9 ms") && html.contains(">3100<"), html);
    assertTrue(html.contains("<th>skipped</th>") && html.contains(">12<"), html);
    assertTrue(html.contains("Stalled operations: <b>3</b>"), html);
    assertTrue(html.contains("still stuck: 1"), html);
    assertTrue(html.contains("recovered: <b>0</b>"), html);
  }

  @Test
  void noResponseColumnsWithoutARate() {
    Map<String, String> data = new TreeMap<>();
    data.put("stats.http.count", "10");
    String html = TelemetryWatcher.statsTable(data);
    assertTrue(!html.contains("service p99"), html);
    assertTrue(!html.contains("<th>skipped</th>"), html);
    assertTrue(!html.contains("Stalled"), html);
  }

  @Test
  void abandonedThreadsGetTheirOwnTable() {
    Map<String, String> data = new TreeMap<>();
    assertEquals("", TelemetryWatcher.abandonedTable(data), "no table when nothing was abandoned");
    data.put("testthread.3.testname", "MongoCRUDTester");
    data.put("abandoned.1.thread", "3");
    data.put("abandoned.1.operation", "mongo-crud");
    data.put("abandoned.1.status", "still stuck");
    data.put("abandoned.1.testfile", "/home/x/config/samples/mongodb/crud-mix.xml");
    data.put("abandoned.2.thread", "5");
    data.put("abandoned.2.status", "recovered after 95.2s");
    String html = TelemetryWatcher.abandonedTable(data);
    assertTrue(html.contains("Abandoned threads"), html);
    assertTrue(html.contains("<td>mongo-crud</td>"), html);
    assertTrue(html.contains(">crud-mix.xml</td>"), "the abandoned table shortens it too: " + html);
    assertTrue(html.contains("<td>recovered after 95.2s</td>"), html);
    assertTrue(html.indexOf("background:#fdd") < html.indexOf("recovered"), "only the stuck row is red: " + html);
    assertTrue(!html.contains("MongoCRUDTester"), html);
  }

  @Test
  void testFilesShowTheirNameWithThePathOnHover() {
    assertEquals("<td title=\"/home/x/config/samples/mongodb/crud-mix.xml\">crud-mix.xml</td>",
        TelemetryWatcher.cell("testfile", "/home/x/config/samples/mongodb/crud-mix.xml"));
    assertEquals("<td title=\"C:\\tests\\a.xml\">a.xml</td>", TelemetryWatcher.cell("testfile", "C:\\tests\\a.xml"));
    assertEquals("<td>/not/a/file/column</td>", TelemetryWatcher.cell("operation", "/not/a/file/column"));
    assertEquals("<td></td>", TelemetryWatcher.cell("testfile", ""));
  }

  @Test
  void explainsAnEmptyTable() {
    assertTrue(TelemetryWatcher.statsTable(new TreeMap<>()).contains("No results yet"));
  }

  @Test
  void completedThreadsAreNamedFinished() {
    assertEquals("Thread -1", TelemetryWatcher.threadLabel("-1", "SetupTester"));
    assertEquals("Finished setup 1", TelemetryWatcher.threadLabel("-1", "Finished"));
    assertEquals("Finished setup 3", TelemetryWatcher.threadLabel("-3", "Finished"));
    assertEquals("Thread 4", TelemetryWatcher.threadLabel("4", "MongoCRUDTester"));
    assertEquals("Finished user 4", TelemetryWatcher.threadLabel("4", "Finished"));
  }
}
