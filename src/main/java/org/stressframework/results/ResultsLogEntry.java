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

/**
 * One timed, pass/fail result.
 *
 * <p>The entry records its creation time, so it can report both the time the
 * operation itself took ({@link #getElapsedRunTime()}, start to stop) and
 * the total time including any queueing before {@link #startTimer()} was
 * called ({@link #getElapsedTotalTime()}). The latter matters for work that
 * is queued, such as asynchronous validation.
 *
 * <p>In rate-paced runs the creation time is replaced by the time the
 * operation was scheduled to start ({@link #setScheduledStart(long)}), so
 * the total time is the response time a user would see, including any wait
 * behind an earlier stall, while the run time is the service time alone.
 * Timing from the schedule is what avoids coordinated omission.
 */
public class ResultsLogEntry implements Cloneable {

  private String identifier;
  // System.nanoTime(): monotonic, so elapsed times are never negative when the wall clock is adjusted
  private long createTime;
  private long startTime;
  private boolean stopped = false;
  private long finishTime;
  private boolean scheduled = false;
  private boolean passed = false;
  private String info;

  public ResultsLogEntry() {
    this("unknown");
  }

  public ResultsLogEntry(String identifier) {
    this.identifier = identifier;
    this.createTime = this.startTime = System.nanoTime();
  }

  @Override
  public ResultsLogEntry clone() {
    try {
      return (ResultsLogEntry) super.clone();
    } catch (CloneNotSupportedException e) {
      throw new AssertionError(e);
    }
  }

  /**
   * Sets when the operation was scheduled to start ({@link System#nanoTime()}),
   * so {@link #getElapsedTotalTime()} measures from the schedule.
   */
  public void setScheduledStart(long nanoTime) {
    createTime = nanoTime;
    scheduled = true;
  }

  /** True if the total time is measured from a scheduled start. */
  public boolean hasScheduledStart() {
    return scheduled;
  }

  public void startTimer() {
    startTime = System.nanoTime();
  }

  public void stopTimer() {
    finishTime = System.nanoTime();
    stopped = true;
  }

  /** Nanoseconds from start to stop, or 0 if not stopped. */
  public long getElapsedRunNanos() {
    return stopped ? finishTime - startTime : 0L;
  }

  /** Nanoseconds from creation (or the scheduled start) to stop, or 0 if not stopped. */
  public long getElapsedTotalNanos() {
    return stopped ? finishTime - createTime : 0L;
  }

  /** Milliseconds from start to stop, or 0 if not stopped. */
  public long getElapsedRunTime() {
    return stopped ? (finishTime - startTime) / 1_000_000L : 0L;
  }

  /** Milliseconds from creation to stop, or 0 if not stopped. */
  public long getElapsedTotalTime() {
    return stopped ? (finishTime - createTime) / 1_000_000L : 0L;
  }

  public void setPassFail(boolean passed) {
    this.passed = passed;
  }

  public boolean getPassFail() {
    return passed;
  }

  public String getPassFailString() {
    return passed ? "PASS" : "FAIL";
  }

  public String getIdentifier() {
    return identifier;
  }

  public void setIdentifier(String identifier) {
    this.identifier = identifier;
  }

  public String getInfo() {
    return info;
  }

  public void setInfo(String info) {
    this.info = info;
  }

  /** {@code PASS - runMillis - totalMillis - identifier [info]} */
  public String format() {
    return getPassFailString() + " - " + getElapsedRunTime() + " - " + getElapsedTotalTime()
        + " - " + identifier + (info == null ? "" : " " + info);
  }

  @Override
  public String toString() {
    return format();
  }
}
