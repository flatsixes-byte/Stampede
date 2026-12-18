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
package org.stressframework.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

import org.stressframework.results.Csv;
import org.stressframework.results.ResponseTimeStats;
import org.stressframework.results.RunResults;
import org.stressframework.results.Slo;

/**
 * Finds the highest rate a test holds: its {@code <load><search>} profile
 * steps the rate up, and each step is judged on its own statistics (from
 * the end of its settling time to the end of the step) against the stress
 * config's SLOs and on whether the test kept up with the step's rate. The
 * first step that fails is the breaking point; the one before it is the
 * highest rate held.
 *
 * <p>The StressManager calls {@link #tick} as time passes (waking at
 * {@link #nextWakeNanos}), stops the run at the break, and calls
 * {@link #finish} at the end.
 */
final class BreakingPointSearch {

  /** A step kept up if at least this share of its rate was done. */
  static final double KEEP_UP = 0.9;

  /** One step's verdict. */
  static final class Step {
    final double rate;
    final double achieved;
    final double p50;
    final double p99;
    final boolean passed;
    final List<String> reasons;

    Step(double rate, double achieved, double p50, double p99, boolean passed, List<String> reasons) {
      this.rate = rate;
      this.achieved = achieved;
      this.p50 = p50;
      this.p99 = p99;
      this.passed = passed;
      this.reasons = reasons;
    }
  }

  private final String testFile;
  private final String testName;
  private final String operation;
  private final LoadProfile profile;
  private final List<Slo> slos;
  private final Consumer<String> out;
  private final ResponseTimeStats window = new ResponseTimeStats();
  private final List<Step> steps = new ArrayList<>();
  private int nextStage;
  private boolean windowOpen;
  private long windowOpenedNanos;
  private Step broke;

  BreakingPointSearch(String testFile, String operation, LoadProfile profile, List<Slo> slos, Consumer<String> out) {
    this.testFile = testFile;
    this.testName = testFile.substring(Math.max(testFile.lastIndexOf('/'), testFile.lastIndexOf('\\')) + 1);
    this.operation = operation;
    this.profile = profile;
    this.slos = slos == null ? Collections.emptyList() : slos;
    this.out = out;
  }

  /** Starts collecting step statistics. */
  void start() {
    ResponseTimeStats.setWindow(window);
    out.accept("breaking-point search on " + operation + " (" + testName + "): " + profile.getSearch()
        + (slos.isEmpty() ? "; no <slos>, so a step fails only when it cannot keep up" : "; each step must meet the <slos>")
        + " and keep up with at least " + Math.round(KEEP_UP * 100) + "% of its rate");
  }

  /** True once a step failed. */
  boolean isBroken() {
    return broke != null;
  }

  private LoadSchedule schedule() {
    LoadSchedule s = StressContext.findLoadSchedule(testFile);
    return s == null || s.getStartNanos() == 0 ? null : s;
  }

  private long settleAt(long start, int stage) {
    return start + Math.round((profile.stageStart(stage) + profile.getSearch().getSettleSeconds()) * 1e9);
  }

  private long endAt(long start, int stage) {
    return start + Math.round(profile.stageEnd(stage) * 1e9);
  }

  /** When the next step settles or ends (System.nanoTime), or -1 before the test has started. */
  long nextWakeNanos() {
    LoadSchedule s = schedule();
    if (s == null || broke != null || nextStage >= profile.getStageCount()) {
      return -1;
    }
    return windowOpen ? endAt(s.getStartNanos(), nextStage) : settleAt(s.getStartNanos(), nextStage);
  }

  /** Opens and closes step windows that are due, judging each step that ended. */
  void tick(long nowNanos) {
    LoadSchedule s = schedule();
    if (s == null) {
      return;
    }
    long start = s.getStartNanos();
    while (broke == null && nextStage < profile.getStageCount()) {
      if (!windowOpen) {
        if (nowNanos < settleAt(start, nextStage)) {
          return;
        }
        window.reset();
        windowOpen = true;
        windowOpenedNanos = nowNanos;
      }
      if (nowNanos < endAt(start, nextStage)) {
        return;
      }
      judge(nextStage, (nowNanos - windowOpenedNanos) / 1e9);
      windowOpen = false;
      nextStage++;
    }
  }

  private void judge(int stage, double seconds) {
    double rate = profile.stageRate(stage);
    Map<String, ResponseTimeStats.Summary> stats = window.summaries();
    ResponseTimeStats.Summary op = stats.get(operation);
    double achieved = op == null || seconds <= 0 ? 0 : op.count / seconds;
    List<String> reasons = new ArrayList<>();
    if (achieved < KEEP_UP * rate) {
      reasons.add("kept up with only " + LoadProfile.rate(Math.round(achieved)) + "/s (every user busy, or the"
          + " system too slow: see BEHIND, and try more users)");
    }
    if (!slos.isEmpty()) {
      for (Slo.SloResult r : Slo.checkAll(slos, stats)) {
        if (!r.passed) {
          reasons.add(r.operation + " " + r.metric + " " + r.actual + " (limit " + r.limit + ")");
        }
      }
    }
    Step step = new Step(rate, achieved, op == null ? 0 : op.p50, op == null ? 0 : op.p99, reasons.isEmpty(),
        reasons);
    steps.add(step);
    String verdict = String.format(Locale.ROOT, "%s/s %s: did %s/s, p50 %s ms, p99 %s ms%s",
        LoadProfile.rate(rate), step.passed ? "PASS" : "FAIL", LoadProfile.rate(Math.round(achieved)),
        ResponseTimeStats.formatMillis(step.p50), ResponseTimeStats.formatMillis(step.p99),
        step.passed ? "" : "; " + String.join("; ", reasons));
    out.accept("STEP " + (stage + 1) + " of " + profile.getStageCount() + ": " + verdict);
    RunResults.logEvent("STEP", "", testName, operation, -1,
        LoadProfile.rate(rate) + "/s " + (step.passed ? "PASS" : "FAIL") + " | step " + (stage + 1) + ": " + verdict);
    if (!step.passed) {
      broke = step;
    }
  }

  /** The highest rate held, or -1 if not even the first step held. */
  double heldRate() {
    double held = -1;
    for (Step s : steps) {
      if (!s.passed) {
        break;
      }
      held = s.rate;
    }
    return held;
  }

  /** What the search found, in one line. */
  String outcome() {
    double held = heldRate();
    String heldText = held < 0 ? "no step held" : operation + " held " + LoadProfile.rate(held) + "/s";
    if (broke != null) {
      return "BREAKING POINT: " + heldText + "; at " + LoadProfile.rate(broke.rate) + "/s it failed: "
          + String.join("; ", broke.reasons);
    }
    if (steps.size() == profile.getStageCount()) {
      return "NO BREAKING POINT up to " + LoadProfile.rate(profile.stageRate(profile.getStageCount() - 1))
          + "/s: every step passed (raise max-rate to look further)";
    }
    return "SEARCH UNFINISHED: the run ended after " + steps.size() + " of " + profile.getStageCount()
        + " steps; " + heldText;
  }

  /** Stops collecting, prints the outcome and saves the steps with the run. */
  void finish(RunResults run) {
    ResponseTimeStats.setWindow(null);
    String outcome = outcome();
    out.accept(outcome);
    if (run == null) {
      return;
    }
    StringBuilder json = new StringBuilder("{\"test\": ").append(Csv.json(testName))
        .append(", \"operation\": ").append(Csv.json(operation))
        .append(", \"search\": ").append(Csv.json(profile.getSearch().toString()))
        .append(", \"held_rate\": ").append(heldRate() < 0 ? "null" : LoadProfile.rate(heldRate()))
        .append(", \"broke_at_rate\": ").append(broke == null ? "null" : LoadProfile.rate(broke.rate))
        .append(", \"outcome\": ").append(Csv.json(outcome))
        .append(", \"steps\": [");
    for (int i = 0; i < steps.size(); i++) {
      Step s = steps.get(i);
      json.append(i == 0 ? "\n    " : ",\n    ")
          .append("{\"rate\": ").append(LoadProfile.rate(s.rate))
          .append(", \"achieved\": ").append(String.format(Locale.ROOT, "%.2f", s.achieved))
          .append(", \"p50_ms\": ").append(Csv.millis(s.p50))
          .append(", \"p99_ms\": ").append(Csv.millis(s.p99))
          .append(", \"passed\": ").append(s.passed)
          .append(", \"reasons\": [");
      for (int k = 0; k < s.reasons.size(); k++) {
        json.append(k == 0 ? "" : ", ").append(Csv.json(s.reasons.get(k)));
      }
      json.append("]}");
    }
    json.append(steps.isEmpty() ? "]}" : "\n  ]}");
    run.putSummarySection("breaking_point", json.toString());
    run.putInfo("breaking_point", outcome);
  }

  List<Step> getSteps() {
    return steps;
  }
}
