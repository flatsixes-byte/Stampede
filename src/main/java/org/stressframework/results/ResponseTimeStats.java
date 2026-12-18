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

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

import org.HdrHistogram.Histogram;

/**
 * Thread-safe response time statistics, kept per named operation.
 *
 * <p>Tracks count, failures, min/max/mean, p50/p90/p95/p99/p99.9 latency and
 * throughput since the stats were created or last reset. Every observation
 * goes into an HdrHistogram at microsecond resolution (3 significant
 * digits), so sub-millisecond operations get real figures, tail percentiles
 * are accurate and memory stays small no matter how long a test runs.
 *
 * <p>Two kinds of time are kept:
 * <ul>
 *   <li><b>service time</b>: from when the operation started to when it
 *       returned, for every operation;</li>
 *   <li><b>response time</b>: for operations paced by a {@code rate}, from
 *       when each was scheduled to start. A stall then shows up in every
 *       operation that had to wait behind it, not only the one that
 *       stalled (no coordinated omission).</li>
 * </ul>
 * The headline figures of a {@link Summary} are response times when the
 * operation was rate-paced, and service times otherwise; both are available
 * as {@link Summary#service} and {@link Summary#response}.
 *
 * <p>The StressManager periodically publishes {@link #global()} summaries to
 * telemetry and the results log.
 */
public class ResponseTimeStats {

  /** Significant digits kept by the histograms (0.1% precision). */
  static final int SIGNIFICANT_DIGITS = 3;

  private static final ResponseTimeStats GLOBAL = new ResponseTimeStats();

  private final Map<String, OperationStats> operations = new ConcurrentHashMap<>();
  private volatile long startMillis = System.currentTimeMillis();

  /** Also given every operation recorded in {@link #global()}, while set (a breaking-point search's step). */
  private static volatile ResponseTimeStats window;

  /** The process-wide statistics shared by all testers. */
  public static ResponseTimeStats global() {
    return GLOBAL;
  }

  /**
   * Sets statistics that also receive everything recorded in
   * {@link #global()}, or null for none: a window over part of a run that
   * can be reset on its own, such as one step of a breaking-point search.
   */
  public static void setWindow(ResponseTimeStats w) {
    if (w == GLOBAL) {
      throw new IllegalArgumentException("the window cannot be the global statistics");
    }
    window = w;
  }

  /** Records an operation timed in milliseconds (service time only). */
  public void record(String operation, long elapsedMillis, boolean success) {
    recordNanos(operation, elapsedMillis * 1_000_000L, -1L, success);
  }

  /**
   * Records one operation.
   *
   * @param serviceNanos time the operation itself took
   * @param responseNanos time from its scheduled start, or negative when it
   *        was not scheduled (no {@code rate})
   */
  public void recordNanos(String operation, long serviceNanos, long responseNanos, boolean success) {
    stats(operation).record(serviceNanos, responseNanos, success);
    ResponseTimeStats w = window;
    if (w != null && this == GLOBAL) {
      w.recordNanos(operation, serviceNanos, responseNanos, success);
    }
  }

  public void record(String operation, ResultsLogEntry entry) {
    recordNanos(operation, entry.getElapsedRunNanos(),
        entry.hasScheduledStart() ? entry.getElapsedTotalNanos() : -1L, entry.getPassFail());
  }

  /**
   * Records scheduled operations that were never sent because the thread
   * fell too far behind its schedule ({@code max-backlog}).
   */
  public void recordSkipped(String operation, long skipped) {
    stats(operation).skip(skipped);
    ResponseTimeStats w = window;
    if (w != null && this == GLOBAL) {
      w.recordSkipped(operation, skipped);
    }
  }

  private OperationStats stats(String operation) {
    return operations.computeIfAbsent(operation, k -> new OperationStats());
  }

  public void reset() {
    operations.clear();
    startMillis = System.currentTimeMillis();
  }

  public Summary summary(String operation) {
    OperationStats s = operations.get(operation);
    return s == null ? null : s.summarize(operation, elapsedSeconds());
  }

  /** Summaries for every operation, sorted by name. */
  public Map<String, Summary> summaries() {
    double elapsed = elapsedSeconds();
    Map<String, Summary> result = new TreeMap<>();
    for (Map.Entry<String, OperationStats> e : operations.entrySet()) {
      result.put(e.getKey(), e.getValue().summarize(e.getKey(), elapsed));
    }
    return result;
  }

  private double elapsedSeconds() {
    return Math.max(0.001, (System.currentTimeMillis() - startMillis) / 1000.0);
  }

  /**
   * Formats milliseconds to 3 significant figures: {@code 0.183}, {@code 4.27},
   * {@code 12.4}, {@code 2179}.
   */
  public static String formatMillis(double ms) {
    if (ms >= 100 || ms == 0) {
      return String.format("%.0f", ms);
    }
    if (ms >= 10) {
      return String.format("%.1f", ms);
    }
    if (ms >= 1) {
      return String.format("%.2f", ms);
    }
    return String.format("%.3f", ms);
  }

  /** Accumulates one operation's timings. */
  static final class OperationStats {
    private final Timings service = new Timings();
    // every operation's response time: an unpaced one starts when it is due,
    // so its response time is its service time. Recording both kinds here
    // keeps a row consistent when tests sharing an operation name mix them
    // (its count and its percentiles then describe the same operations).
    private final Timings response = new Timings();
    private boolean paced;
    private long failures;
    private long skipped;

    synchronized void record(long serviceNanos, long responseNanos, boolean success) {
      service.add(serviceNanos);
      response.add(responseNanos >= 0 ? responseNanos : serviceNanos);
      paced |= responseNanos >= 0;
      if (!success) {
        failures++;
      }
    }

    synchronized void skip(long n) {
      skipped += Math.max(0, n);
    }

    synchronized Summary summarize(String name, double elapsedSeconds) {
      return new Summary(name, service.count, failures, skipped, service.latency(),
          paced ? response.latency() : null, service.count / elapsedSeconds);
    }
  }

  /** One kind of timing: exact count/min/max/sum plus a histogram for percentiles. */
  static final class Timings {
    // auto-resizing, so it only grows as far as the slowest value recorded
    private final Histogram histogram = new Histogram(SIGNIFICANT_DIGITS);
    private long count;
    private long minNanos = Long.MAX_VALUE;
    private long maxNanos = Long.MIN_VALUE;
    private double sumNanos;

    void add(long nanos) {
      nanos = Math.max(0L, nanos);
      histogram.recordValue(nanos / 1_000L);
      count++;
      minNanos = Math.min(minNanos, nanos);
      maxNanos = Math.max(maxNanos, nanos);
      sumNanos += nanos;
    }

    Latency latency() {
      if (count == 0) {
        return new Latency(0, 0, 0, 0, 0, 0, 0, 0);
      }
      return new Latency(minNanos / 1e6, maxNanos / 1e6, sumNanos / count / 1e6,
          pct(50), pct(90), pct(95), pct(99), pct(99.9));
    }

    private double pct(double p) {
      // the histogram rounds up within its precision; never report more than the exact max
      return Math.min(histogram.getValueAtPercentile(p) / 1_000.0, maxNanos / 1e6);
    }
  }

  /** Latency figures in milliseconds. */
  public static final class Latency {
    public final double min;
    public final double max;
    public final double mean;
    public final double p50;
    public final double p90;
    public final double p95;
    public final double p99;
    public final double p999;

    Latency(double min, double max, double mean, double p50, double p90, double p95, double p99, double p999) {
      this.min = min;
      this.max = max;
      this.mean = mean;
      this.p50 = p50;
      this.p90 = p90;
      this.p95 = p95;
      this.p99 = p99;
      this.p999 = p999;
    }

    @Override
    public String toString() {
      return "min=" + formatMillis(min) + " mean=" + formatMillis(mean) + " p50=" + formatMillis(p50)
          + " p90=" + formatMillis(p90) + " p95=" + formatMillis(p95) + " p99=" + formatMillis(p99)
          + " p99.9=" + formatMillis(p999) + " max=" + formatMillis(max);
    }
  }

  /**
   * An immutable snapshot of one operation's statistics, in milliseconds.
   * The headline figures (min ... max) are response times when the
   * operation was rate-paced ({@link #isPaced()}), service times otherwise.
   */
  public static final class Summary {
    public final String operation;
    public final long count;
    public final long failures;
    /** Scheduled operations skipped because the thread fell behind ({@code max-backlog}). */
    public final long skipped;
    public final double min;
    public final double max;
    public final double mean;
    public final double p50;
    public final double p90;
    public final double p95;
    public final double p99;
    public final double p999;
    /** Service times: the operation alone. */
    public final Latency service;
    /** Response times from the scheduled start, or null when the operation was not rate-paced. */
    public final Latency response;
    public final double throughputPerSecond;

    Summary(String operation, long count, long failures, long skipped, Latency service, Latency response,
            double throughputPerSecond) {
      this.operation = operation;
      this.count = count;
      this.failures = failures;
      this.skipped = skipped;
      this.service = service;
      this.response = response;
      Latency headline = response != null ? response : service;
      this.min = headline.min;
      this.max = headline.max;
      this.mean = headline.mean;
      this.p50 = headline.p50;
      this.p90 = headline.p90;
      this.p95 = headline.p95;
      this.p99 = headline.p99;
      this.p999 = headline.p999;
      this.throughputPerSecond = throughputPerSecond;
    }

    /** True if the operation was paced by a rate, so the headline figures are response times. */
    public boolean isPaced() {
      return response != null;
    }

    @Override
    public String toString() {
      StringBuilder sb = new StringBuilder(operation).append(" count=").append(count)
          .append(" failures=").append(failures);
      if (skipped > 0) {
        sb.append(" skipped=").append(skipped);
      }
      sb.append(' ').append(isPaced() ? response : service)
          .append(String.format(" tput=%.2f/s", throughputPerSecond));
      if (isPaced()) {
        sb.append(" (response times from the schedule; service p50=").append(formatMillis(service.p50))
            .append(" p99=").append(formatMillis(service.p99))
            .append(" max=").append(formatMillis(service.max)).append(')');
      }
      return sb.toString();
    }
  }
}
