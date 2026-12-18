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

import org.stressframework.util.XmlUtils;
import org.w3c.dom.Element;

/**
 * A test's load over time: a total arrival rate for all of its users,
 * in stages.
 *
 * <pre>
 * &lt;load arrivals="poisson"&gt;
 *   &lt;stage duration="2m" rate="100"/&gt;      hold 100 operations a second
 *   &lt;stage duration="5m" to-rate="500"/&gt;   ramp from the previous rate to 500
 *   &lt;stage duration="30s" rate="1500"/&gt;   a spike
 * &lt;/load&gt;
 * </pre>
 *
 * <p>{@code duration} is seconds, or a number with {@code s}, {@code m} or
 * {@code h}. A stage with {@code rate} holds it; with {@code to-rate} it
 * ramps there from the previous stage's rate (or from {@code rate} when it
 * has both). {@code arrivals} is {@code poisson} (random gaps, the way
 * independent users arrive; the default) or {@code even}.
 *
 * <p>A breaking-point search holds rising rates in steps until one misses
 * the stress config's SLOs or cannot be kept up (see {@link Search}):
 *
 * <pre>
 * &lt;load&gt;
 *   &lt;search start="500" step="50%" step-duration="20s" max-rate="50000"/&gt;
 * &lt;/load&gt;
 * </pre>
 */
public final class LoadProfile {

  /** How starts are spaced. */
  public enum Arrivals { POISSON, EVEN }

  /** One stage: from {@code from} to {@code to} operations a second over {@code seconds}. */
  static final class Stage {
    final double seconds;
    final double from;
    final double to;

    Stage(double seconds, double from, double to) {
      this.seconds = seconds;
      this.from = from;
      this.to = to;
    }
  }

  /**
   * A breaking-point search: steps from {@code start} operations a second,
   * each {@code step} higher ({@code 500}) or a percentage higher
   * ({@code 50%}), held for {@code step-duration}, up to {@code max-rate}.
   * Each step is judged on its own statistics, from {@code settle} into the
   * step (default: a fifth of the step, at most 5 s) to its end.
   */
  public static final class Search {
    final double start;
    final double step;
    final boolean stepIsPercent;
    final double stepSeconds;
    final double maxRate;
    final double settleSeconds;

    Search(double start, double step, boolean stepIsPercent, double stepSeconds, double maxRate,
           double settleSeconds) {
      if (!(start > 0) || !(step > 0) || !(maxRate >= start)) {
        throw new IllegalArgumentException("<search> needs start > 0, step > 0 and max-rate >= start");
      }
      if (!(settleSeconds >= 0) || settleSeconds >= stepSeconds) {
        throw new IllegalArgumentException("<search settle> must be shorter than step-duration");
      }
      this.start = start;
      this.step = step;
      this.stepIsPercent = stepIsPercent;
      this.stepSeconds = stepSeconds;
      this.maxRate = maxRate;
      this.settleSeconds = settleSeconds;
    }

    /** The rates to try, in order. */
    List<Double> rates() {
      List<Double> rates = new ArrayList<>();
      for (double r = start; r <= maxRate * (1 + 1e-9); ) {
        rates.add(r);
        double next = stepIsPercent ? r * (1 + step / 100.0) : r + step;
        // whole numbers read better in reports: round percentage steps
        r = stepIsPercent && next >= 10 ? Math.round(next) : next;
        if (rates.size() > 1000) {
          throw new IllegalArgumentException("<search> would take more than 1000 steps: raise step or lower max-rate");
        }
      }
      return rates;
    }

    public double getSettleSeconds() {
      return settleSeconds;
    }

    public double getStepSeconds() {
      return stepSeconds;
    }

    @Override
    public String toString() {
      return "from " + rate(start) + "/s, " + (stepIsPercent ? rate(step) + "% higher" : rate(step) + "/s higher")
          + " each " + duration(stepSeconds) + ", up to " + rate(maxRate) + "/s";
    }
  }

  private final Arrivals arrivals;
  private final List<Stage> stages;
  private final double totalSeconds;
  private final Search search;

  LoadProfile(Arrivals arrivals, List<Stage> stages) {
    this(arrivals, stages, null);
  }

  LoadProfile(Arrivals arrivals, List<Stage> stages, Search search) {
    if (stages.isEmpty()) {
      throw new IllegalArgumentException("<load> needs at least one <stage>");
    }
    this.arrivals = arrivals;
    this.search = search;
    this.stages = Collections.unmodifiableList(new ArrayList<>(stages));
    double t = 0;
    for (Stage s : stages) {
      t += s.seconds;
    }
    this.totalSeconds = t;
  }

  /** Reads a {@code <load>} element. */
  public static LoadProfile fromElement(Element e) {
    String a = e.getAttribute("arrivals").trim().toLowerCase(Locale.ROOT);
    Arrivals arrivals;
    switch (a) {
      case "": case "poisson": arrivals = Arrivals.POISSON; break;
      case "even": arrivals = Arrivals.EVEN; break;
      default: throw new IllegalArgumentException("<load arrivals=\"" + a + "\">: expected poisson or even");
    }
    List<Element> children = XmlUtils.childElements(e);
    if (children.size() == 1 && "search".equals(children.get(0).getTagName())) {
      Search search = searchFrom(children.get(0));
      List<Stage> steps = new ArrayList<>();
      for (double r : search.rates()) {
        steps.add(new Stage(search.stepSeconds, r, r));
      }
      return new LoadProfile(arrivals, steps, search);
    }
    List<Stage> stages = new ArrayList<>();
    double previous = 0;
    for (Element s : children) {
      if ("search".equals(s.getTagName())) {
        throw new IllegalArgumentException("a <load> with a <search> holds nothing else");
      }
      if (!"stage".equals(s.getTagName())) {
        throw new IllegalArgumentException("<load> holds only <stage> elements, not <" + s.getTagName() + ">");
      }
      double seconds = parseDuration(s.getAttribute("duration"));
      String rate = s.getAttribute("rate").trim();
      String toRate = s.getAttribute("to-rate").trim();
      if (rate.isEmpty() && toRate.isEmpty()) {
        throw new IllegalArgumentException("a <stage> needs rate or to-rate");
      }
      double from = rate.isEmpty() ? previous : nonNegative(rate);
      double to = toRate.isEmpty() ? from : nonNegative(toRate);
      stages.add(new Stage(seconds, from, to));
      previous = to;
    }
    return new LoadProfile(arrivals, stages);
  }

  private static Search searchFrom(Element s) {
    String step = s.getAttribute("step").trim();
    if (step.isEmpty()) {
      throw new IllegalArgumentException("<search> needs a step (e.g. 500, or 50%)");
    }
    boolean percent = step.endsWith("%");
    double stepValue = nonNegative(percent ? step.substring(0, step.length() - 1).trim() : step);
    double stepSeconds = parseDuration(s.getAttribute("step-duration"));
    String settle = s.getAttribute("settle").trim();
    double settleSeconds = settle.isEmpty() ? Math.min(5, stepSeconds / 5) : parseSettle(settle);
    String start = s.getAttribute("start").trim();
    String max = s.getAttribute("max-rate").trim();
    if (start.isEmpty() || max.isEmpty()) {
      throw new IllegalArgumentException("<search> needs start and max-rate");
    }
    return new Search(nonNegative(start), stepValue, percent, stepSeconds, nonNegative(max), settleSeconds);
  }

  private static double parseSettle(String text) {
    return "0".equals(text) ? 0 : parseDuration(text);
  }

  private static double nonNegative(String v) {
    double d = Double.parseDouble(v);
    if (d < 0 || Double.isNaN(d) || Double.isInfinite(d)) {
      throw new IllegalArgumentException("a rate must be 0 or more: " + v);
    }
    return d;
  }

  /** Seconds from {@code 90}, {@code 90s}, {@code 1.5m} or {@code 2h}. */
  static double parseDuration(String text) {
    String t = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
    if (t.isEmpty()) {
      throw new IllegalArgumentException("a <stage> needs a duration");
    }
    double scale = 1;
    char unit = t.charAt(t.length() - 1);
    if (unit == 's' || unit == 'm' || unit == 'h') {
      scale = unit == 'h' ? 3600 : unit == 'm' ? 60 : 1;
      t = t.substring(0, t.length() - 1).trim();
    }
    double d = Double.parseDouble(t) * scale;
    if (!(d > 0)) {
      throw new IllegalArgumentException("a stage duration must be more than 0: " + text);
    }
    return d;
  }

  public Arrivals getArrivals() {
    return arrivals;
  }

  /** The breaking-point search this profile was made from, or null. */
  public Search getSearch() {
    return search;
  }

  /** When stage {@code i} starts, in seconds into the profile. */
  public double stageStart(int i) {
    return stageEnd(i) - stages.get(i).seconds;
  }

  /** The rate stage {@code i} ends at (a step's rate, in a search). */
  public double stageRate(int i) {
    return stages.get(i).to;
  }

  public double getTotalSeconds() {
    return totalSeconds;
  }

  public int getStageCount() {
    return stages.size();
  }

  /** The stage at {@code sec} seconds into the profile, or -1 past the end. */
  public int stageAt(double sec) {
    double end = 0;
    for (int i = 0; i < stages.size(); i++) {
      end += stages.get(i).seconds;
      if (sec < end) {
        return i;
      }
    }
    return -1;
  }

  /** When stage {@code i} ends, in seconds into the profile. */
  public double stageEnd(int i) {
    double end = 0;
    for (int k = 0; k <= i; k++) {
      end += stages.get(k).seconds;
    }
    return end;
  }

  /** The rate at {@code sec} seconds into the profile, or -1 past the end. */
  public double rateAt(double sec) {
    int i = stageAt(sec);
    if (i < 0) {
      return -1;
    }
    Stage s = stages.get(i);
    double into = sec - (stageEnd(i) - s.seconds);
    return s.from + (s.to - s.from) * (into / s.seconds);
  }

  /**
   * The time after {@code sec} by which {@code work} operations are
   * expected (the integral of the rate from {@code sec} equals {@code work}),
   * or +infinity if the profile ends first. Each stage's rate is a straight
   * line, so this is solved exactly, even from a rate of 0.
   */
  double advance(double sec, double work) {
    double remaining = work;
    for (int i = Math.max(0, stageAt(sec)); i < stages.size(); i++) {
      Stage s = stages.get(i);
      double start = stageEnd(i) - s.seconds;
      double x0 = Math.max(0, sec - start);
      if (x0 >= s.seconds) {
        continue;
      }
      double slope = (s.to - s.from) / s.seconds;
      double r0 = s.from + slope * x0;
      // operations expected over the rest of this stage
      double rest = (r0 + s.to) / 2 * (s.seconds - x0);
      if (rest < remaining) {
        remaining -= rest;
        continue;
      }
      double dx;
      if (Math.abs(slope) < 1e-12) {
        dx = remaining / r0;
      } else {
        // r0*dx + slope*dx^2/2 = remaining
        dx = (-r0 + Math.sqrt(Math.max(0, r0 * r0 + 2 * slope * remaining))) / slope;
      }
      return start + x0 + Math.min(dx, s.seconds - x0);
    }
    return Double.POSITIVE_INFINITY;
  }

  /** E.g. "stage 2 of 5: ramp 100 to 500/s over 5m". */
  public String describe(int i) {
    Stage s = stages.get(i);
    String what = s.from == s.to ? "hold " + rate(s.from) + "/s" : "ramp " + rate(s.from) + " to " + rate(s.to) + "/s";
    return "stage " + (i + 1) + " of " + stages.size() + ": " + what + " for " + duration(s.seconds);
  }

  /** The rate a stage starts at, for short labels. */
  public String label(int i) {
    Stage s = stages.get(i);
    return s.from == s.to ? rate(s.from) + "/s" : rate(s.from) + ">" + rate(s.to) + "/s";
  }

  public static String rate(double r) {
    return r == Math.rint(r) ? Long.toString((long) r) : String.format(Locale.ROOT, "%.2f", r);
  }

  static String duration(double sec) {
    if (sec >= 3600 && sec % 3600 == 0) {
      return (long) (sec / 3600) + "h";
    }
    if (sec >= 60 && sec % 60 == 0) {
      return (long) (sec / 60) + "m";
    }
    return rate(sec) + "s";
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder(arrivals.name().toLowerCase(Locale.ROOT) + " arrivals");
    for (int i = 0; i < stages.size(); i++) {
      sb.append("; ").append(describe(i));
    }
    return sb.toString();
  }
}
