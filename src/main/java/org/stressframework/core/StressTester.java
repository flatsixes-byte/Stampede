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

import java.util.Date;

import org.stressframework.connection.ConnectionData;
import org.stressframework.results.ResponseTimeStats;
import org.stressframework.results.ResultsLogEntry;
import org.stressframework.results.ResultsLogger;
import org.stressframework.results.ResultsLoggers;
import org.stressframework.results.RunResults;
import org.stressframework.util.RandomUtils;
import org.stressframework.util.TimeUtils;
import org.stressframework.validation.ValidationManager;

/**
 * Base class for every tester. One instance runs on one test thread.
 *
 * <p>To add a new kind of test:
 * <ol>
 *   <li>extend this class (or, more simply, {@link IterativeStressTester}),
 *       with a public no-arg constructor;</li>
 *   <li>return a unique name from {@link #getTestType()};</li>
 *   <li>register it - list it in
 *       {@code META-INF/services/org.stressframework.core.StressTester},
 *       add a {@code stress.extension.N} property, or just use the fully
 *       qualified class name as the {@code <testtype>}.</li>
 * </ol>
 *
 * <p>Lifecycle: no-arg construction, {@link #initialize(TestData, String)},
 * {@link #runTest()}. A tester must check {@link #isAlive()} regularly and
 * stop promptly once it turns false.
 */
public abstract class StressTester implements LoadableStressTester {

  /** Default pause used by {@link #sleepBetweenIterations()} when no sleeptime is configured. */
  public static final int DEFAULT_MAX_SLEEP_TIME = 500;

  protected TestData testData;
  protected String threadName;
  protected volatile boolean alive = true;
  private volatile boolean abandoned = false;
  private long runStartMillis;

  public StressTester() {
  }

  @Override
  public abstract String getTestType();

  @Override
  public TestData getTestDataInstance(String fileName) throws Exception {
    return new TestData(fileName);
  }

  @Override
  public void initialize(TestData data, String threadName) throws Exception {
    this.testData = data;
    this.threadName = threadName;
    this.alive = true;
  }

  /** Runs the whole test. Must return promptly once {@link #isAlive()} is false. */
  public abstract void runTest() throws Exception;

  /** Hook: open connections to the system under test. */
  public void connect() throws Exception {
  }

  /** Hook: close connections to the system under test. */
  public void disconnect() {
  }

  public void setAlive(boolean alive) {
    this.alive = alive;
  }

  public boolean isAlive() {
    return alive;
  }

  // -------------------------------------------------------------- stalls

  /**
   * Hook: called by the {@link StallWatchdog}, on its own thread, when an
   * operation has run past its max time. Make the stuck call fail if you
   * can, e.g. by closing the connection it is blocked on. The thread is
   * interrupted as well. Must return promptly and must not throw.
   */
  public void abortOperation() {
  }

  /**
   * Hook: called on the test thread after a stalled operation returns,
   * before the next one starts, e.g. to reopen a connection that
   * {@link #abortOperation()} closed.
   */
  protected void recoverAfterStall() throws Exception {
  }

  /**
   * True once the {@link StallWatchdog} has given up on this tester's
   * thread: its user slot is free for a replacement and its telemetry is
   * silenced, so the replacement's thread row is not overwritten.
   */
  public boolean isAbandoned() {
    return abandoned;
  }

  void markAbandoned() {
    abandoned = true;
    alive = false;
  }

  public TestData getTestData() {
    return testData;
  }

  public String getThreadName() {
    return threadName;
  }

  // -------------------------------------------------------------- output

  /** Prints a timestamped message (when {@code toscreen} is true). */
  public void message(String msg) {
    if (testData == null || testData.getToScreen()) {
      System.out.println(TimeUtils.getTimeString() + " (Thread=" + threadName + ") " + msg);
    }
  }

  public void startRun() {
    runStartMillis = System.currentTimeMillis();
  }

  public void endRun() {
    message("Test took: " + (System.currentTimeMillis() - runStartMillis) + "ms");
  }

  // -------------------------------------------------------------- pacing

  /**
   * Sleeps a random time up to the configured {@code sleeptime}
   * (or {@link #DEFAULT_MAX_SLEEP_TIME} when none is set).
   */
  public void sleepBetweenIterations() throws InterruptedException {
    int maxSleep = testData == null ? 0 : testData.getMaxSleepTime();
    sleepBetweenIterations(maxSleep == 0 ? DEFAULT_MAX_SLEEP_TIME : maxSleep);
  }

  /** Sleeps a random time in [1, maxSleepTime] milliseconds. */
  public void sleepBetweenIterations(long maxSleepTime) throws InterruptedException {
    RandomUtils.randomSleep(maxSleepTime);
  }

  // -------------------------------------------------------------- telemetry

  /**
   * Publishes {@code testthread.<threadName>.<field>} - the keys the
   * TelemetryWatcher thread page displays.
   */
  protected void sendThreadTelemetry(String field, String value) {
    if (abandoned) {
      return;
    }
    StressContext.sendTelemetry("testthread." + threadName + "." + field, value);
  }

  /** Announces this thread on the telemetry stream. */
  protected void initTelemetry() {
    sendThreadTelemetry("testname", getTestType());
    sendThreadTelemetry("testfile", testData == null ? "" : testData.getDataFileName());
    sendThreadTelemetry("starttime", new Date().toString());
    sendThreadTelemetry("counter", "0");
  }

  protected void setTestName(String name) {
    sendThreadTelemetry("testname", name);
  }

  protected void updateCounter(long count) {
    sendThreadTelemetry("counter", Long.toString(count));
  }

  // -------------------------------------------------------------- results

  /** The test file's name without its folder, e.g. {@code crud-mix.xml}; empty if unknown. */
  public String getTestFileName() {
    String f = testData == null ? null : testData.getDataFileName();
    return f == null || f.isEmpty() ? "" : new java.io.File(f).getName();
  }

  /** The results log configured by {@code <logfilename>}, or null. */
  protected ResultsLogger getResultsLogger() {
    return testData == null ? null : ResultsLoggers.get(testData.getLogFileName());
  }

  /**
   * Records a finished entry: in the response time stats under
   * {@code operation}, and in the results log subject to {@code logoption}
   * ({@code none}, {@code failures}, anything else logs everything).
   */
  protected void recordResult(String operation, ResultsLogEntry entry) {
    ResponseTimeStats.global().record(operation, entry);
    RunResults.logOperation(threadName, getTestFileName(), operation, entry);
    String option = testData == null ? "" : testData.getLogOption();
    if ("none".equalsIgnoreCase(option)) {
      return;
    }
    if (("failures".equalsIgnoreCase(option) || "errors".equalsIgnoreCase(option)) && entry.getPassFail()) {
      return;
    }
    ResultsLogger logger = getResultsLogger();
    if (logger != null) {
      logger.logResult(entry);
    }
  }

  protected void logMessage(String msg) {
    ResultsLogger logger = getResultsLogger();
    if (logger != null) {
      logger.logMessage(msg);
    }
  }

  // -------------------------------------------------------------- services

  protected ConnectionData getConnectionData() {
    return StressContext.getConnectionData();
  }

  protected ValidationManager getValidationManager() {
    return StressContext.getValidationManager();
  }

  @Override
  public String toString() {
    return getTestType() + " [thread " + threadName + "]";
  }
}
