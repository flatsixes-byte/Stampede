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

import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Thread-safe response time statistics, kept per named operation.
 *
 * <p>Tracks count, failures, min/max/mean and, from a fixed-size reservoir
 * sample, p50/p90/p95/p99 latency, plus throughput since the stats were
 * created or last reset. Memory use is bounded no matter how long a test runs.
 *
 * <p>These are service times: from when the operation started to when it
 * returned. Operations paced by a {@code rate} also get response times
 * ({@link Summary#response}), measured from when each was scheduled to
 * start, so a stall shows up in every operation that had to wait behind it
 * rather than only in the one that stalled (no coordinated omission).
 *
 * <p>The StressManager periodically publishes {@link #global()} summaries to
 * telemetry and the results log.
 */
public class ResponseTimeStats {

  public static final int DEFAULT_RESERVOIR_SIZE = 10_000;

  private static final ResponseTimeStats GLOBAL = new ResponseTimeStats();

  private final Map<String, OperationStats> operations = new ConcurrentHashMap<>();
  private final int reservoirSize;
  private volatile long startMillis = System.currentTimeMillis();

  public ResponseTimeStats() {
    this(DEFAULT_RESERVOIR_SIZE);
  }

  public ResponseTimeStats(int reservoirSize) {
    this.reservoirSize = reservoirSize;
  }

  /** The process-wide statistics shared by all testers. */
  public static ResponseTimeStats global() {
    return GLOBAL;
  }

  public void record(String operation, long elapsedMillis, boolean success) {
    record(operation, elapsedMillis, -1L, success);
  }

  /**
   * Records one operation.
   *
   * @param responseMillis time from the scheduled start, or negative when the
   *        operation was not scheduled (no {@code rate})
   */
  public void record(String operation, long serviceMillis, long responseMillis, boolean success) {
    operations.computeIfAbsent(operation, k -> new OperationStats(reservoirSize))
        .record(serviceMillis, responseMillis, success);
  }

  public void record(String operation, ResultsLogEntry entry) {
    record(operation, entry.getElapsedRunTime(),
        entry.hasScheduledStart() ? entry.getElapsedTotalTime() : -1L, entry.getPassFail());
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

  /** Accumulates one operation's timings. */
  static final class OperationStats {
    private final Samples service;
    private Samples response;
    private final int reservoirSize;
    private long failures;

    OperationStats(int reservoirSize) {
      this.reservoirSize = reservoirSize;
      this.service = new Samples(reservoirSize);
    }

    synchronized void record(long serviceMillis, long responseMillis, boolean success) {
      service.add(serviceMillis);
      if (responseMillis >= 0) {
        if (response == null) {
          response = new Samples(reservoirSize);
        }
        response.add(responseMillis);
      }
      if (!success) {
        failures++;
      }
    }

    synchronized Summary summarize(String name, double elapsedSeconds) {
      return new Summary(name, service.count, failures, service.latency(),
          response == null ? null : response.latency(), service.count / elapsedSeconds);
    }
  }

  /** Count, min/max/sum and a uniform reservoir sample of one kind of timing. */
  static final class Samples {
    private final long[] reservoir;
    private long count;
    private long min = Long.MAX_VALUE;
    private long max = Long.MIN_VALUE;
    private long sum;

    Samples(int reservoirSize) {
      this.reservoir = new long[Math.max(1, reservoirSize)];
    }

    void add(long millis) {
      if (count < reservoir.length) {
        reservoir[(int) count] = millis;
      } else {
        // reservoir sampling keeps a uniform sample of all observations
        long slot = ThreadLocalRandom.current().nextLong(count + 1);
        if (slot < reservoir.length) {
          reservoir[(int) slot] = millis;
        }
      }
      count++;
      min = Math.min(min, millis);
      max = Math.max(max, millis);
      sum += millis;
    }

    Latency latency() {
      int n = (int) Math.min(count, reservoir.length);
      long[] sample = Arrays.copyOf(reservoir, n);
      Arrays.sort(sample);
      return new Latency(count == 0 ? 0 : min, count == 0 ? 0 : max,
          count == 0 ? 0.0 : (double) sum / count,
          percentile(sample, 50), percentile(sample, 90),
          percentile(sample, 95), percentile(sample, 99));
    }

    private static long percentile(long[] sorted, double pct) {
      if (sorted.length == 0) {
        return 0;
      }
      int idx = (int) Math.ceil(pct / 100.0 * sorted.length) - 1;
      return sorted[Math.max(0, Math.min(idx, sorted.length - 1))];
    }
  }

  /** Latency figures in milliseconds. */
  public static final class Latency {
    public final long min;
    public final long max;
    public final double mean;
    public final long p50;
    public final long p90;
    public final long p95;
    public final long p99;

    Latency(long min, long max, double mean, long p50, long p90, long p95, long p99) {
      this.min = min;
      this.max = max;
      this.mean = mean;
      this.p50 = p50;
      this.p90 = p90;
      this.p95 = p95;
      this.p99 = p99;
    }
  }

  /**
   * An immutable snapshot of one operation's statistics. Times are in
   * milliseconds; the top-level figures are service times.
   */
  public static final class Summary {
    public final String operation;
    public final long count;
    public final long failures;
    public final long min;
    public final long max;
    public final double mean;
    public final long p50;
    public final long p90;
    public final long p95;
    public final long p99;
    /** Response times from the scheduled start, or null when the operation was not rate-paced. */
    public final Latency response;
    public final double throughputPerSecond;

    Summary(String operation, long count, long failures, Latency service, Latency response,
            double throughputPerSecond) {
      this.operation = operation;
      this.count = count;
      this.failures = failures;
      this.min = service.min;
      this.max = service.max;
      this.mean = service.mean;
      this.p50 = service.p50;
      this.p90 = service.p90;
      this.p95 = service.p95;
      this.p99 = service.p99;
      this.response = response;
      this.throughputPerSecond = throughputPerSecond;
    }

    @Override
    public String toString() {
      String s = String.format(
          "%s count=%d failures=%d min=%d mean=%.1f p50=%d p90=%d p95=%d p99=%d max=%d tput=%.2f/s",
          operation, count, failures, min, mean, p50, p90, p95, p99, max, throughputPerSecond);
      if (response != null) {
        s += String.format(" response: mean=%.1f p50=%d p90=%d p95=%d p99=%d max=%d",
            response.mean, response.p50, response.p90, response.p95, response.p99, response.max);
      }
      return s;
    }
  }
}
