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

import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

class PrometheusExportTest {

  /** A sample line: a name, optional labels, a number. */
  private static final Pattern SAMPLE = Pattern.compile(
      "[a-zA-Z_:][a-zA-Z0-9_:]*(\\{[a-zA-Z_][a-zA-Z0-9_]*=\"(\\\\.|[^\"\\\\])*\"(,[a-zA-Z_][a-zA-Z0-9_]*=\"(\\\\.|[^\"\\\\])*\")*\\})?"
          + " (-?[0-9]+(\\.[0-9]+)?(E-?[0-9]+)?|[+-]Inf)");

  private static Map<String, String> telemetry() {
    Map<String, String> data = new TreeMap<>();
    data.put("StressManager.current_running", "7");
    data.put("StressManager.users_started", "12");
    data.put("StressManager.starttime", "Thu Dec 17 17:17:30 PST 2026");
    data.put("StressManager.stalled", "1");
    data.put("stats.mongo-mix.count", "900");
    data.put("stats.mongo-mix.failures", "3");
    data.put("stats.mongo-mix.p50_ms", "1.5");
    data.put("stats.mongo-mix.p99_ms", "250");
    data.put("stats.mongo-mix.mean_ms", "2");
    data.put("stats.mongo-mix.max_ms", "900");
    data.put("stats.mongo-mix.paced", "true");
    data.put("stats.mongo-mix.svc_p99_ms", "40");
    data.put("stats.mongo-mix.read.count", "500");
    data.put("db.errors.timeout", "2");
    data.put("db.records.written", "10000");
    data.put("dbserver.gauge.cache MB.used@localhost:27017", "29.5");
    data.put("dbserver.counter.operations.reads@localhost:27017", "26935697");
    data.put("testthread.1.counter", "15");
    data.put("other.value", "x");
    return data;
  }

  @Test
  void writesTheTextFormat() {
    String text = PrometheusExport.render(telemetry());
    for (String line : text.split("\n")) {
      assertTrue(line.startsWith("# HELP ") || line.startsWith("# TYPE ") || SAMPLE.matcher(line).matches(),
          "not valid: " + line);
    }
    assertTrue(text.endsWith("\n"));
    assertTrue(text.contains("# TYPE stampede_users_running gauge\nstampede_users_running 7\n"), text);
    assertTrue(text.contains("stampede_users_started_total 12\n"), text);
    assertTrue(text.contains("stampede_threads_stalled_total 1\n"), text);
    assertTrue(text.contains("stampede_operations_total{operation=\"mongo-mix\"} 900\n"), text);
    assertTrue(text.contains("stampede_operations_total{operation=\"mongo-mix.read\"} 500\n"), "dotted step names: " + text);
    assertTrue(text.contains("stampede_operation_failures_total{operation=\"mongo-mix\"} 3\n"), text);
    assertTrue(text.contains("# TYPE stampede_response_time_seconds summary\n"), text);
    assertTrue(text.contains("stampede_response_time_seconds{operation=\"mongo-mix\",quantile=\"0.5\"} 0.0015\n"), text);
    assertTrue(text.contains("stampede_response_time_seconds{operation=\"mongo-mix\",quantile=\"0.99\"} 0.25\n"), text);
    assertTrue(text.contains("stampede_response_time_seconds_sum{operation=\"mongo-mix\"} 1.8\n"), "mean x count: " + text);
    assertTrue(text.contains("stampede_response_time_seconds_count{operation=\"mongo-mix\"} 900\n"), text);
    assertTrue(text.contains("stampede_response_time_max_seconds{operation=\"mongo-mix\"} 0.9\n"), text);
    assertTrue(text.contains("stampede_service_time_seconds{operation=\"mongo-mix\",quantile=\"0.99\"} 0.04\n"), text);
    assertTrue(text.contains("stampede_db_errors_total{category=\"timeout\"} 2\n"), text);
    assertTrue(text.contains("stampede_db_records_written_total 10000\n"), text);
    assertTrue(text.contains("# TYPE stampede_db_server_cache_mb_used gauge\n"
        + "stampede_db_server_cache_mb_used{server=\"localhost:27017\"} 29.5\n"), text);
    assertTrue(text.contains("stampede_db_server_operations_reads_total{server=\"localhost:27017\"} 26935697\n"), text);
    assertFalse(text.contains("starttime") || text.contains("other") || text.contains("testthread"), text);
  }

  @Test
  void eachFamilyIsDeclaredOnce() {
    String text = PrometheusExport.render(telemetry());
    assertEquals(1, text.split("# TYPE stampede_response_time_seconds ", -1).length - 1, text);
    assertEquals(1, text.split("# TYPE stampede_operations_total ", -1).length - 1, text);
  }

  @Test
  void labelValuesAreEscaped() {
    Map<String, String> data = new TreeMap<>();
    data.put("stats.say \"hi\"\\now.count", "1");
    String text = PrometheusExport.render(data);
    assertTrue(text.contains("stampede_operations_total{operation=\"say \\\"hi\\\"\\\\now\"} 1\n"), text);
    assertEquals("cache_mb_used", PrometheusExport.sanitize("Cache MB.used"));
  }

  @Test
  void nothingToExportIsEmpty() {
    assertEquals("", PrometheusExport.render(new TreeMap<>()));
  }
}
