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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The run folders under a results directory, newest first, with the
 * headline figures of each from its summary.json: for the telemetry page's
 * list of earlier runs.
 */
public final class RunIndex {

  /** A run folder's name: {@code <yyyy-MM-dd_HH-mm-ss>_<name>}, maybe with a {@code -2} suffix. */
  static final Pattern RUN_FOLDER = Pattern.compile("\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}_[A-Za-z0-9._-]+");

  /** The files of a run folder that may be served, with their content types. */
  private static final String[][] FILES = {
      {"report.html", "text/html; charset=utf-8"},
      {"summary.json", "application/json; charset=utf-8"},
      {"summary.csv", "text/csv; charset=utf-8"},
      {"events.csv", "text/csv; charset=utf-8"},
      {"telemetry.jsonl", "application/x-ndjson; charset=utf-8"},
      {"operations.csv.gz", "application/gzip"},
      {"results.log", "text/plain; charset=utf-8"},
      {"console.log", "text/plain; charset=utf-8"}};

  private RunIndex() {
  }

  /** One run's headline figures. Missing ones are null. */
  public static final class Run {
    public final String folder;
    public final String name;
    public final String started;
    public final String ended;
    public final Long seconds;
    public final Long operations;
    public final Long failures;
    /** null when the run had no SLOs. */
    public final Boolean sloPassed;
    public final Long stalled;
    public final boolean hasReport;

    Run(Path dir, Map<String, Object> summary) {
      this.folder = dir.getFileName().toString();
      Map<String, Object> run = Json.obj(summary.get("run"));
      this.name = run.containsKey("name") ? Json.str(run.get("name")) : folder.substring(Math.min(20, folder.length()));
      this.started = Json.str(run.get("started"));
      this.ended = Json.str(run.get("ended"));
      LocalDateTime s = RunReport.parseTime(started);
      LocalDateTime e = RunReport.parseTime(ended);
      this.seconds = s != null && e != null ? Duration.between(s, e).getSeconds() : null;
      long ops = 0;
      long fails = 0;
      boolean any = false;
      for (Object o : Json.list(summary.get("operations"))) {
        Map<String, Object> m = Json.obj(o);
        String op = Json.str(m.get("operation"));
        // whole operations only: CRUD steps and connects are counted inside them
        if (op.contains(".")) {
          continue;
        }
        any = true;
        ops += (long) Json.num(m.get("count"));
        fails += (long) Json.num(m.get("failures"));
      }
      this.operations = any ? ops : null;
      this.failures = any ? fails : null;
      Object slo = summary.get("slo_passed");
      this.sloPassed = slo == null ? null : Boolean.valueOf(Json.str(slo));
      double st = Json.num(Json.obj(summary.get("stalls")).get("stalled"));
      this.stalled = Double.isNaN(st) ? null : (long) st;
      this.hasReport = Files.isRegularFile(dir.resolve("report.html"));
    }

    /** Still running, or killed before it could finish. */
    public boolean isOpen() {
      return ended.isEmpty();
    }
  }

  /** The newest {@code max} run folders under {@code resultsDir}, newest first. */
  public static List<Run> list(Path resultsDir, int max) {
    if (!Files.isDirectory(resultsDir)) {
      return Collections.emptyList();
    }
    List<Path> folders;
    try (Stream<Path> s = Files.list(resultsDir)) {
      folders = s.filter(p -> RUN_FOLDER.matcher(p.getFileName().toString()).matches())
          .filter(p -> Files.isRegularFile(p.resolve("summary.json")))
          .sorted(Collections.reverseOrder())
          .limit(max)
          .collect(Collectors.toList());
    } catch (IOException e) {
      return Collections.emptyList();
    }
    List<Run> runs = new ArrayList<>();
    for (Path p : folders) {
      try {
        runs.add(new Run(p, Json.parseObject(new String(Files.readAllBytes(p.resolve("summary.json")),
            StandardCharsets.UTF_8))));
      } catch (IOException | RuntimeException e) {
        // a summary being rewritten, or broken: leave the run out
      }
    }
    return runs;
  }

  /**
   * The file {@code file} of run folder {@code folder} under
   * {@code resultsDir}, or null unless the folder is a run folder and the
   * file one of the run files: nothing else can be reached.
   */
  public static Path runFile(Path resultsDir, String folder, String file) {
    if (folder == null || file == null || !RUN_FOLDER.matcher(folder).matches() || contentType(file) == null) {
      return null;
    }
    Path base = resultsDir.toAbsolutePath().normalize();
    Path p = base.resolve(folder).resolve(file).normalize();
    return p.startsWith(base) && Files.isRegularFile(p) ? p : null;
  }

  /** The run folder {@code folder} under {@code resultsDir}, or null. */
  public static Path runDir(Path resultsDir, String folder) {
    if (folder == null || !RUN_FOLDER.matcher(folder).matches()) {
      return null;
    }
    Path p = resultsDir.toAbsolutePath().normalize().resolve(folder);
    return Files.isDirectory(p) ? p : null;
  }

  /** The content type of a run file, or null if it is not one. */
  public static String contentType(String file) {
    for (String[] f : FILES) {
      if (f[0].equals(file)) {
        return f[1];
      }
    }
    return null;
  }

  /** The names of the files a run folder may hold, in display order. */
  public static List<String> fileNames() {
    List<String> names = new ArrayList<>();
    for (String[] f : FILES) {
      names.add(f[0]);
    }
    return names;
  }
}
