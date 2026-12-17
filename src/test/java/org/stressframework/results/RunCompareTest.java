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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RunCompareTest {

  @TempDir
  Path dir;

  private Path run(String folder, String ops) throws Exception {
    Path d = Files.createDirectories(dir.resolve(folder));
    Files.write(d.resolve("summary.json"), ("{\n  \"run\": {\"name\": \"x\", \"started\": \"2026-12-17T10:00:00.000\"},\n"
        + "  \"operations\": [" + ops + "]\n}\n").getBytes(StandardCharsets.UTF_8));
    return d;
  }

  private static String op(String name, long count, long failures, double p50, double p99, double perSec) {
    return String.format(java.util.Locale.ROOT, "{\"operation\":\"%s\",\"count\":%d,\"failures\":%d,\"p50_ms\":%s,"
        + "\"p99_ms\":%s,\"p999_ms\":%s,\"throughput_per_sec\":%s}", name, count, failures, p50, p99, p99, perSec);
  }

  private String out;

  private int compare(String... args) {
    ByteArrayOutputStream buf = new ByteArrayOutputStream();
    int code = RunCompare.main(Arrays.asList(args), new PrintStream(buf, true));
    out = buf.toString();
    return code;
  }

  @Test
  void flagsRegressionsButNotNoise() throws Exception {
    Path a = run("2026-12-17_10-00-00_cfg", op("slow", 20000, 0, 5, 10, 100) + "," + op("tiny", 20000, 0, 0.05, 0.1, 100)
        + "," + op("errs", 1000, 0, 1, 2, 100) + "," + op("gone", 10, 0, 1, 1, 1)
        + "," + op("few", 500, 0, 1, 2, 100));
    Path b = run("2026-12-17_11-00-00_cfg", op("slow", 20000, 0, 5, 13, 100) + "," + op("tiny", 20000, 0, 0.09, 0.3, 100)
        + "," + op("errs", 1000, 5, 1, 2, 80) + "," + op("new", 10, 0, 1, 1, 1)
        + "," + op("few", 500, 0, 1, 9, 100));
    assertEquals(3, compare(a.toString(), b.toString()));
    assertTrue(out.contains("REGRESSION: p99, p99.9"), out);
    assertTrue(out.lines().filter(l -> l.startsWith("few")).noneMatch(l -> l.contains("REGRESSION")),
        "500 operations are too few to judge p99: " + out);
    assertTrue(out.lines().filter(l -> l.startsWith("tiny")).noneMatch(l -> l.contains("REGRESSION")),
        "sub-millisecond changes under min-ms are noise: " + out);
    assertTrue(out.contains("REGRESSION: errors, throughput"), out);
    assertTrue(out.contains("only in A (1): gone") && out.contains("only in B (1): new"), out);
    assertTrue(out.contains("2 operations regressed"), out);
  }

  @Test
  void noRegressionExitsZero() throws Exception {
    Path a = run("2026-12-17_10-00-00_cfg", op("op", 1000, 0, 5, 10, 100));
    Path b = run("2026-12-17_11-00-00_cfg", op("op", 1000, 0, 4, 10.5, 105));
    assertEquals(0, compare(a.toString(), b.toString()));
    assertTrue(out.contains("no regressions"), out);
  }

  @Test
  void oneRunIsComparedWithThePreviousRunOfTheSameConfig() throws Exception {
    run("2026-12-17_09-00-00_cfg", op("op", 1, 0, 1, 1, 1));
    Path prev = run("2026-12-17_10-00-00_cfg", op("op", 1, 0, 1, 1, 1));
    run("2026-12-17_10-30-00_other", op("op", 1, 0, 1, 1, 1));
    Path latest = run("2026-12-17_11-00-00_cfg", op("op", 1, 0, 1, 1, 1));
    assertEquals(prev.toAbsolutePath(), RunCompare.previousRun(latest));
    assertEquals(0, compare(latest.toString()));
    assertTrue(out.contains("baseline (A): 2026-12-17_10-00-00_cfg"), out);
    assertEquals(2, compare(dir.resolve("2026-12-17_09-00-00_cfg").toString()));
    assertEquals(2, RunCompare.main(Collections.emptyList(), new PrintStream(new ByteArrayOutputStream())));
  }
}
