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

import org.stressframework.results.ResponseTimeStats;
import org.stressframework.results.ResultsLogEntry;
import org.stressframework.results.RunResults;

/**
 * The easy way to write a tester: implement {@link #runIteration(long)} to
 * perform one operation against the system under test, and the framework
 * does the rest.
 *
 * <p>{@link #runTest()} runs {@code numloops} x {@code iterations}
 * operations (stopping early when {@code duration} expires or the thread is
 * stopped). Each operation is timed, logged pass/fail to the results log,
 * recorded in the response time stats and counted on telemetry. Optional
 * {@code rate} throttling and random {@code sleeptime} pauses are applied
 * between operations. With a {@code rate}, each operation's response time is
 * measured from when it was scheduled to start, so waiting behind a stall
 * is counted. With a {@code maxtime} (or the run's {@code max-time}), the
 * {@link StallWatchdog} fails and aborts operations that run too long.
 *
 * <pre>
 * public class PingTester extends IterativeStressTester {
 *   public String getTestType() { return "PingTester"; }
 *   protected boolean runIteration(long i) throws Exception {
 *     return InetAddress.getByName(testData.getParameter("host")).isReachable(1000);
 *   }
 * }
 * </pre>
 */
public abstract class IterativeStressTester extends StressTester {

  private long iterationCount = 0;

  /**
   * Performs one operation.
   *
   * @param iteration a 0-based count of operations performed by this tester
   * @return true if the operation succeeded; throwing also counts as failure
   */
  protected abstract boolean runIteration(long iteration) throws Exception;

  /** Hook: runs once before the first iteration (after {@link #connect()}). */
  protected void setUp() throws Exception {
  }

  /** Hook: runs once after the last iteration (before {@link #disconnect()}). */
  protected void tearDown() {
  }

  /** The name operations are recorded under in the stats. */
  protected String getOperationName() {
    String name = testData == null ? null : testData.getOperationName();
    return name != null ? name : getTestType();
  }

  /** Number of operations performed so far. */
  public long getIterationCount() {
    return iterationCount;
  }

  /** A step of an iteration whose outcome is pass (true) or fail (false). */
  @FunctionalInterface
  public interface Step {
    boolean run() throws Exception;
  }

  /**
   * Times one step of an iteration and records it in the stats and results
   * log as {@code <operation>.<stepName>}, so that each step of a multi-step
   * iteration (e.g. create/read/update/delete) gets its own percentiles.
   * An exception is recorded as a failure and rethrown.
   */
  protected boolean timed(String stepName, Step step) throws Exception {
    String op = getOperationName() + "." + stepName;
    ResultsLogEntry entry = new ResultsLogEntry("thread " + threadName + " " + op + " " + iterationCount);
    entry.startTimer();
    boolean ok = false;
    try {
      ok = step.run();
      return ok;
    } catch (Exception e) {
      entry.setInfo(describeFailure(e));
      throw e;
    } finally {
      entry.stopTimer();
      entry.setPassFail(ok);
      recordResult(op, entry);
    }
  }

  /** Text recorded in the results log for a failed step; subclasses may add detail. */
  protected String describeFailure(Exception e) {
    return e.toString();
  }

  private volatile boolean workDone;

  /**
   * Ends the run when there is no more work (for example, every file has
   * been loaded). Call it from {@link #runIteration}; that iteration is not
   * counted or recorded.
   */
  protected void endOfWork() {
    workDone = true;
  }

  /** A start-up step: {@link #connect()} or {@link #setUp()}. */
  @FunctionalInterface
  private interface StartupStep {
    void run() throws Exception;
  }

  /**
   * Runs a start-up step under the stall watchdog, so a connect or setup
   * that hangs is caught like a stalled operation. If it stalls, a failure
   * is recorded as {@code <operation>.<step>}; if it then fails, the thread
   * ends with a clear error and the stress manager starts a replacement.
   */
  private void startupStep(StallWatchdog watchdog, String step, StartupStep body) throws Exception {
    String name = getOperationName() + "." + step;
    StallWatchdog.Watch watch = watchdog.begin(this, name, testData.getMaxTimeMillis());
    ResultsLogEntry entry = new ResultsLogEntry("thread " + threadName + " " + name);
    entry.startTimer();
    Exception failure = null;
    try {
      body.run();
    } catch (Exception e) {
      failure = e;
    } finally {
      if (watch != null) {
        watch.end();
      }
    }
    if (watch == null || !watch.isStalled()) {
      if (failure != null) {
        throw failure;
      }
      return;
    }
    Thread.interrupted(); // clear the watchdog's interrupt
    entry.stopTimer();
    entry.setPassFail(false);
    entry.setInfo("STALLED (over max time of " + watch.getMaxMillis() + " ms) in " + step
        + (failure == null ? "" : " " + failure));
    recordResult(name, entry);
    if (failure != null) {
      throw new IllegalStateException(step + " stalled (over max time of " + watch.getMaxMillis() + " ms)", failure);
    }
  }

  /**
   * With {@code max-backlog}: when the thread is further behind its schedule
   * than that many operations, skips the oldest missed ones (counted as
   * {@code skipped} in the stats) instead of sending them all late.
   *
   * @return the scheduled start to continue from
   */
  private long skipBacklog(String operation, long nextStart, long intervalNanos) {
    long maxBacklog = testData.getMaxBacklog();
    if (maxBacklog < 0) {
      return nextStart;
    }
    long behind = (System.nanoTime() - nextStart) / intervalNanos;
    if (behind <= maxBacklog) {
      return nextStart;
    }
    long skip = behind - maxBacklog;
    recordSkipped(operation, skip, "was " + behind + " operations behind schedule");
    return nextStart + skip * intervalNanos;
  }

  /** Spin for the last part of a wait: sleeping is not that precise. */
  static final long SPIN_NANOS = 100_000L;

  /**
   * Waits until {@code targetNanos} (System.nanoTime) without starting late.
   * A plain sleep wakes late by a share of its length: macOS lets a timer
   * fire up to 25% late (at most about 5 ms) to save power, so an 80 ms
   * sleep wakes about 4 ms late, and with a schedule that lateness would be
   * counted as response time. So this naps for three quarters of what is
   * left (early even when the nap runs 25% over), again and again, and spins
   * for the last 0.1 ms.
   */
  static void sleepUntil(long targetNanos) throws InterruptedException {
    long remaining;
    while ((remaining = targetNanos - System.nanoTime()) > SPIN_NANOS) {
      long nap = remaining * 3 / 4 - SPIN_NANOS;
      if (nap <= 0) {
        break;
      }
      // parkNanos, not Thread.sleep: sleep(ms, ns) rounds up to whole milliseconds
      java.util.concurrent.locks.LockSupport.parkNanos(nap);
      if (Thread.interrupted()) {
        throw new InterruptedException();
      }
    }
    while (targetNanos - System.nanoTime() > 0) {
      if (Thread.interrupted()) {
        throw new InterruptedException();
      }
      Thread.onSpinWait();
    }
  }

  private void recordSkipped(String operation, long skip, String why) {
    ResponseTimeStats.global().recordSkipped(operation, skip);
    RunResults.logSkipped(threadName, getTestFileName(), operation, skip);
    logMessage("thread " + threadName + " " + operation + " " + why + "; skipped " + skip
        + " (max-backlog " + testData.getMaxBacklog() + ")");
  }

  /** Logs what a claim on the shared load schedule reported: skips, a new stage, falling behind. */
  private void reportClaim(String operation, LoadSchedule schedule, LoadSchedule.Claim claim) {
    if (claim.skipped > 0) {
      recordSkipped(operation, claim.skipped, "fell behind the load profile");
    }
    if (claim.newStage >= 0) {
      String what = operation + " " + schedule.getProfile().describe(claim.newStage);
      logMessage(what);
      RunResults.logEvent("STAGE", threadName, getTestFileName(), operation, -1,
          schedule.getProfile().label(claim.newStage) + " | " + what);
    }
    if (claim.behindSeconds > 0) {
      String what = String.format(java.util.Locale.ROOT, "%s is %.1f s behind its load profile: every user is busy;"
          + " add users (max-users) or the system cannot take this rate", operation, claim.behindSeconds);
      logMessage(what);
      RunResults.logEvent("BEHIND", threadName, getTestFileName(), operation, -1, what);
    }
  }

  @Override
  public void runTest() throws Exception {
    initTelemetry();
    startRun();
    String operation = getOperationName();
    int loops = Math.max(1, testData.getNumOfLoops());
    int iterations = Math.max(1, testData.getIterations());
    LoadProfile profile = testData.getLoadProfile();
    LoadSchedule schedule = profile == null ? null
        : StressContext.getLoadSchedule(testData.getDataFileName(), profile);
    // with a load profile the test runs until the profile ends
    long operations = schedule != null ? Long.MAX_VALUE : (long) loops * iterations;
    long duration = testData.getDurationSeconds();
    long deadline = duration > 0 ? System.currentTimeMillis() + duration * 1000L : Long.MAX_VALUE;
    double rate = testData.getRate();
    long intervalNanos = rate > 0 ? (long) (1_000_000_000L / rate) : 0L;
    boolean sleepConfigured = testData.getMaxSleepTime() > 0;
    StallWatchdog watchdog = StressContext.getStallWatchdog();

    try {
      startupStep(watchdog, "connect", this::connect);
      startupStep(watchdog, "setup", this::setUp);
      // the schedule starts once connected, so connecting is not counted as waiting
      long nextStart = System.nanoTime();
      outer:
      for (long n = 0; n < operations && alive; n++) {
        if (System.currentTimeMillis() >= deadline) {
          break outer;
        }
        boolean paced = schedule != null || intervalNanos > 0;
        long scheduledStart;
        if (schedule != null) {
          LoadSchedule.Claim claim = schedule.claim(System.nanoTime(), testData.getMaxBacklog());
          reportClaim(operation, schedule, claim);
          if (claim.end) {
            break outer;
          }
          scheduledStart = claim.startNanos;
        } else {
          if (intervalNanos > 0) {
            nextStart = skipBacklog(operation, nextStart, intervalNanos);
          }
          scheduledStart = nextStart;
          nextStart += intervalNanos;
        }
        if (paced) {
          // after a stall the start is already past, so the backlog is sent at once
          sleepUntil(scheduledStart);
        }

        ResultsLogEntry entry = new ResultsLogEntry("thread " + threadName + " " + operation + " " + iterationCount);
        if (paced) {
          entry.setScheduledStart(scheduledStart);
        }
        entry.startTimer();
        StallWatchdog.Watch watch = watchdog.begin(this, operation, testData.getMaxTimeMillis());
        boolean ok;
        try {
          ok = runIteration(iterationCount);
        } catch (InterruptedException e) {
          if (watch == null || !watch.isStalled()) {
            Thread.currentThread().interrupt();
            break outer;
          }
          ok = false;
          entry.setInfo(e.toString());
        } catch (Exception e) {
          ok = false;
          entry.setInfo(e.toString());
        } finally {
          if (watch != null) {
            watch.end();
          }
        }
        boolean stalled = watch != null && watch.isStalled();
        if (stalled) {
          Thread.interrupted(); // clear the watchdog's interrupt
          ok = false;
          entry.setInfo("STALLED (over max time of " + watch.getMaxMillis() + " ms)"
              + (entry.getInfo() == null ? "" : " " + entry.getInfo()));
        }
        if (workDone) {
          break outer;
        }
        entry.stopTimer();
        entry.setPassFail(ok);
        recordResult(operation, entry);

        iterationCount++;
        updateCounter(iterationCount);

        if (stalled && alive) {
          try {
            recoverAfterStall();
          } catch (Exception e) {
            logMessage("thread " + threadName + " could not recover after a stall: " + e);
          }
        }
        if (sleepConfigured && alive) {
          sleepBetweenIterations();
        }
      }
    } finally {
      try {
        tearDown();
      } finally {
        disconnect();
        setTestName("Finished");
        logMessage("thread " + threadName + " " + getTestType() + " complete after " + iterationCount + " operations"
            + (isAbandoned() ? " (abandoned after a stall)" : ""));
        endRun();
      }
    }
  }
}
