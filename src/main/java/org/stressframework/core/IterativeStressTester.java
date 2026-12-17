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
    ResponseTimeStats.global().recordSkipped(operation, skip);
    RunResults.logSkipped(threadName, getTestFileName(), operation, skip);
    logMessage("thread " + threadName + " " + operation + " was " + behind
        + " operations behind schedule; skipped " + skip + " (max-backlog " + maxBacklog + ")");
    return nextStart + skip * intervalNanos;
  }

  @Override
  public void runTest() throws Exception {
    initTelemetry();
    startRun();
    String operation = getOperationName();
    int loops = Math.max(1, testData.getNumOfLoops());
    int iterations = Math.max(1, testData.getIterations());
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
      for (int loop = 0; loop < loops && alive; loop++) {
        for (int i = 0; i < iterations && alive; i++) {
          if (System.currentTimeMillis() >= deadline) {
            break outer;
          }
          if (intervalNanos > 0) {
            nextStart = skipBacklog(operation, nextStart, intervalNanos);
          }
          long scheduledStart = nextStart;
          if (intervalNanos > 0) {
            // after a stall the wait is negative, so the backlog is sent at once
            long wait = nextStart - System.nanoTime();
            if (wait > 0) {
              Thread.sleep(wait / 1_000_000L, (int) (wait % 1_000_000L));
            }
            nextStart += intervalNanos;
          }

          ResultsLogEntry entry = new ResultsLogEntry("thread " + threadName + " " + operation + " " + iterationCount);
          if (intervalNanos > 0) {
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
