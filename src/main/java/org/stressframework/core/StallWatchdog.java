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

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.stressframework.results.RunResults;
import org.stressframework.util.TimeUtils;

/**
 * Catches operations that stall: one shared background thread that watches
 * every operation in flight and acts on any that run past their
 * {@code maxtime}.
 *
 * <ol>
 *   <li><b>Stalled.</b> When an operation passes its max time, the watchdog
 *       logs it with the thread's stack trace, asks the tester to abort the
 *       call ({@link StressTester#abortOperation()}, e.g. close its
 *       connection) and interrupts the thread. If the call returns, the
 *       operation is recorded as a failure and the thread carries on.</li>
 *   <li><b>Abandoned.</b> If the thread is still stuck {@code abandon-after}
 *       later, it is given up on: its user slot is freed so the stress
 *       manager starts a replacement, and its telemetry is silenced. If the
 *       call ever returns, it is counted as recovered and the thread ends.
 *       An abandoned thread's memory stays in use while it is stuck; an
 *       optional cap ({@link #setMaxAbandoned(int)}) limits how many can be.</li>
 * </ol>
 *
 * <p>Each abandoned thread is also published as a row,
 * {@code abandoned.<n>.<field>} (thread, test, testfile, operation, started,
 * abandoned, running_for, finished, status), which the telemetry page lists under the
 * thread table. Abandoned operations stay watched: running_for is updated
 * every check until the call returns.
 *
 * <p>Counts are published as {@code StressManager.stalled},
 * {@code StressManager.abandoned}, {@code StressManager.abandoned_now}
 * (abandoned threads still stuck) and {@code StressManager.recovered}.
 */
public final class StallWatchdog {

  /** Max time for operations when neither the stress config nor the test sets one. */
  public static final long DEFAULT_MAX_MILLIS = 60_000L;
  public static final long DEFAULT_ABANDON_AFTER_MILLIS = 30_000L;
  public static final long DEFAULT_CHECK_INTERVAL_MILLIS = 1_000L;
  /** Shortest check interval used for tight max times. */
  public static final long MIN_CHECK_INTERVAL_MILLIS = 50L;

  private final long checkIntervalMillis;
  // a quarter of the smallest max time seen, so a stall is caught within 25% of its limit
  private volatile long effectiveIntervalMillis;
  private volatile long defaultMaxMillis = DEFAULT_MAX_MILLIS;
  private volatile long abandonAfterMillis = DEFAULT_ABANDON_AFTER_MILLIS;
  private volatile int maxAbandoned = 0;

  private final Set<Watch> inFlight = ConcurrentHashMap.newKeySet();
  private final AtomicLong stalled = new AtomicLong();
  private final AtomicLong abandoned = new AtomicLong();
  private final AtomicLong abandonedNow = new AtomicLong();
  private final AtomicLong recovered = new AtomicLong();

  private Thread thread;
  private volatile boolean running = true;

  public StallWatchdog() {
    this(DEFAULT_CHECK_INTERVAL_MILLIS);
  }

  public StallWatchdog(long checkIntervalMillis) {
    this.checkIntervalMillis = Math.max(1L, checkIntervalMillis);
    this.effectiveIntervalMillis = this.checkIntervalMillis;
  }

  /** Max time for tests that set none; 0 turns the watchdog off for them. */
  public void setDefaultMaxMillis(long millis) {
    defaultMaxMillis = Math.max(0L, millis);
  }

  /**
   * How often in-flight operations are checked: once a second, or a quarter
   * of the smallest max time in use if that is shorter (at least 50 ms).
   */
  public long getCheckIntervalMillis() {
    return effectiveIntervalMillis;
  }

  public long getDefaultMaxMillis() {
    return defaultMaxMillis;
  }

  /** How long a stalled thread gets to come back before it is abandoned. */
  public void setAbandonAfterMillis(long millis) {
    abandonAfterMillis = Math.max(0L, millis);
  }

  public long getAbandonAfterMillis() {
    return abandonAfterMillis;
  }

  /**
   * Most abandoned threads allowed to be stuck at once (0 = no limit). At
   * the limit, stalled threads are left in their slots instead of being
   * replaced, so the load drops instead of memory growing.
   */
  public void setMaxAbandoned(int max) {
    maxAbandoned = Math.max(0, max);
  }

  public long getStalledCount() {
    return stalled.get();
  }

  public long getAbandonedCount() {
    return abandoned.get();
  }

  /** Abandoned threads that are still stuck. */
  public long getAbandonedNowCount() {
    return abandonedNow.get();
  }

  public long getRecoveredCount() {
    return recovered.get();
  }

  /**
   * Starts watching the calling thread's current operation.
   *
   * @param testMaxMillis the test's own max time: negative means use the
   *        default, 0 means not watched
   * @return the watch to {@link Watch#end() end} when the operation
   *         returns, or null when it is not watched
   */
  public Watch begin(StressTester tester, String operation, long testMaxMillis) {
    long max = testMaxMillis < 0 ? defaultMaxMillis : testMaxMillis;
    if (max <= 0 || !running) {
      return null;
    }
    long quarter = Math.max(MIN_CHECK_INTERVAL_MILLIS, max / 4);
    if (quarter < effectiveIntervalMillis) {
      effectiveIntervalMillis = quarter;
    }
    ensureStarted();
    Watch w = new Watch(tester, operation, max);
    inFlight.add(w);
    return w;
  }

  private synchronized void ensureStarted() {
    if (thread == null) {
      thread = new Thread(this::watch, "stall-watchdog");
      thread.setDaemon(true);
      thread.start();
    }
  }

  /** Stops the watchdog thread; operations still in flight are no longer watched. */
  public synchronized void shutdown() {
    running = false;
    if (thread != null) {
      thread.interrupt();
    }
  }

  private void watch() {
    while (running) {
      try {
        Thread.sleep(effectiveIntervalMillis);
      } catch (InterruptedException e) {
        return;
      }
      check(System.nanoTime());
    }
  }

  /** One pass over the operations in flight. */
  void check(long nowNanos) {
    for (Watch w : inFlight) {
      w.check(nowNanos);
    }
  }

  private void publishCounts() {
    StressContext.sendTelemetry("StressManager.stalled", Long.toString(stalled.get()));
    StressContext.sendTelemetry("StressManager.abandoned", Long.toString(abandoned.get()));
    StressContext.sendTelemetry("StressManager.abandoned_now", Long.toString(abandonedNow.get()));
    StressContext.sendTelemetry("StressManager.recovered", Long.toString(recovered.get()));
  }

  private static String stackTrace(Thread t) {
    StringBuilder sb = new StringBuilder();
    for (StackTraceElement e : t.getStackTrace()) {
      sb.append("\n    at ").append(e);
    }
    return sb.toString();
  }

  private static String seconds(long nanos) {
    return String.format("%.1fs", nanos / 1e9);
  }

  /** One operation being watched. */
  public final class Watch {
    private static final int RUNNING = 0;
    private static final int STALLED = 1;
    private static final int ABANDONED = 2;

    private final StressTester tester;
    private final Thread owner = Thread.currentThread();
    private final String operation;
    private final long maxMillis;
    private final long startNanos = System.nanoTime();
    private int state = RUNNING;
    private long stalledAtNanos;
    private long abandonedId;
    private boolean ended;
    private boolean capWarned;

    private Watch(StressTester tester, String operation, long maxMillis) {
      this.tester = tester;
      this.operation = operation;
      this.maxMillis = maxMillis;
    }

    public long getMaxMillis() {
      return maxMillis;
    }

    /** True once the operation has run past its max time. */
    public synchronized boolean isStalled() {
      return state != RUNNING;
    }

    public synchronized boolean isAbandoned() {
      return state == ABANDONED;
    }

    /**
     * Stops watching; call when the operation returns, however it returns.
     * Once this returns, the watchdog will not interrupt the thread for this
     * operation, so a stalled caller can safely clear its interrupt flag.
     */
    public void end() {
      int finalState;
      synchronized (this) {
        if (ended) {
          return;
        }
        ended = true;
        finalState = state;
      }
      inFlight.remove(this);
      if (finalState == ABANDONED) {
        abandonedNow.decrementAndGet();
        recovered.incrementAndGet();
        String after = seconds(System.nanoTime() - startNanos);
        String finished = TimeUtils.isoTimestamp(System.currentTimeMillis());
        publishRow("running_for", after);
        publishRow("finished", finished);
        publishRow("status", "recovered after " + after);
        report("RECOVERED", "abandoned " + operation + " finished at " + finished + " after running "
            + after + "; the thread will end", false);
        publishCounts();
      }
    }

    private void check(long nowNanos) {
      boolean stalledNow = false;
      boolean abandonedNowFlag = false;
      boolean capReached = false;
      synchronized (this) {
        if (ended) {
          return;
        }
        if (state == ABANDONED) {
          // still watched: keep the row's running time current until the call returns
          publishRow("running_for", seconds(nowNanos - startNanos));
          return;
        }
        if (state == RUNNING && nowNanos - startNanos > TimeUnit.MILLISECONDS.toNanos(maxMillis)) {
          state = STALLED;
          stalledAtNanos = nowNanos;
          stalledNow = true;
          // interrupt while holding the lock so it can never land after end()
          owner.interrupt();
        } else if (state == STALLED && !capWarned
            && nowNanos - stalledAtNanos > TimeUnit.MILLISECONDS.toNanos(abandonAfterMillis)) {
          if (maxAbandoned > 0 && abandonedNow.get() >= maxAbandoned) {
            capWarned = true;
            capReached = true;
          } else {
            abandonedNowFlag = true;
          }
        }
        if (abandonedNowFlag) {
          state = ABANDONED;
          tester.markAbandoned();
          // counted and published under the lock so a recovery in end() always comes after
          abandonedId = abandoned.incrementAndGet();
          abandonedNow.incrementAndGet();
          long nowMillis = System.currentTimeMillis();
          TestData data = tester.getTestData();
          publishRow("thread", tester.getThreadName());
          publishRow("test", tester.getTestType());
          publishRow("testfile", data == null ? "" : data.getDataFileName());
          publishRow("operation", operation);
          publishRow("started", TimeUtils.isoTimestamp(nowMillis - TimeUnit.NANOSECONDS.toMillis(nowNanos - startNanos)));
          publishRow("abandoned", TimeUtils.isoTimestamp(nowMillis));
          publishRow("running_for", seconds(nowNanos - startNanos));
          publishRow("status", "still stuck");
          owner.interrupt();
        }
      }
      if (capReached) {
        report("STALLED", operation + " is still stuck, but " + maxAbandoned
            + " abandoned threads are already stuck (max-abandoned); leaving this one in its slot", false);
      }
      if (stalledNow) {
        stalled.incrementAndGet();
        report("STALLED", operation + " has run " + seconds(nowNanos - startNanos)
            + ", over its max time of " + seconds(TimeUnit.MILLISECONDS.toNanos(maxMillis))
            + "; aborting it", true);
        try {
          tester.abortOperation();
        } catch (RuntimeException e) {
          report("STALLED", "abortOperation failed: " + e, false);
        }
        publishCounts();
      } else if (abandonedNowFlag) {
        report("ABANDONED", operation + " is still stuck after " + seconds(nowNanos - startNanos)
            + "; abandoning the thread and starting a replacement", true);
        publishCounts();
      }
    }

    private void publishRow(String field, String value) {
      StressContext.sendTelemetry("abandoned." + abandonedId + "." + field, value);
    }

    private void report(String what, String detail, boolean withStack) {
      String msg = what + " thread " + tester.getThreadName() + " (" + owner.getName() + "): " + detail
          + (withStack ? stackTrace(owner) : "");
      System.out.println(TimeUtils.logTimestamp() + " " + msg);
      tester.logMessage(msg);
      RunResults.logEvent(what, tester.getThreadName(), tester.getTestFileName(), operation,
          System.nanoTime() - startNanos, detail);
    }
  }
}
