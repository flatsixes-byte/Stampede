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

/**
 * One test thread: reads a test config, creates the matching tester through
 * the {@link TesterRegistry} and runs it, {@code loops} times over (a fresh
 * tester each time).
 */
public class TestRunner extends Thread {

  private final String testFile;
  private final int position;
  private final int loops;
  private volatile StressTester tester;
  private volatile boolean stopRequested = false;
  private volatile String testType = "?";
  private volatile Throwable failure;
  private volatile boolean abandoned;

  public TestRunner(String testFile, int position) {
    this(testFile, position, 1);
  }

  public TestRunner(String testFile, int position, int loops) {
    super("stress-" + position);
    // the run waits for its runners itself; daemon so an abandoned (stuck) one cannot keep the JVM alive
    setDaemon(true);
    this.testFile = testFile;
    this.position = position;
    this.loops = Math.max(1, loops);
  }

  @Override
  public void run() {
    try {
      for (int i = 0; i < loops && !stopRequested; i++) {
        testType = new TestData(testFile).getTestType();
        StressTester t = TesterRegistry.newTester(testType);
        tester = t;
        TestData data = t.getTestDataInstance(testFile);
        t.initialize(data, Integer.toString(position));
        if (stopRequested) {
          t.setAlive(false);
          break;
        }
        t.runTest();
        if (t.isAbandoned()) {
          break;
        }
        System.out.println("Thread #" + position + ": finished loop #" + (i + 1) + " of " + testType);
      }
    } catch (Throwable e) {
      failure = e;
      System.out.println("Thread #" + position + " (" + testFile + ") failed: " + e);
      e.printStackTrace();
    } finally {
      StressTester t = tester;
      if (t != null && t.isAbandoned()) {
        abandoned = true;
      }
      tester = null;
    }
  }

  /** Asks the running tester to stop at its next check. */
  public void setStop() {
    stopRequested = true;
    StressTester t = tester;
    if (t != null) {
      t.setAlive(false);
    }
  }

  public String getTestFile() {
    return testFile;
  }

  public int getPosition() {
    return position;
  }

  public StressTester getTester() {
    return tester;
  }

  /** True if the stall watchdog gave up on this runner's tester; its slot can be reused. */
  public boolean isAbandoned() {
    StressTester t = tester;
    return abandoned || (t != null && t.isAbandoned());
  }

  /** True while the runner is running and has not been abandoned. */
  public boolean isActive() {
    return isAlive() && !isAbandoned();
  }

  /**
   * Waits until the runner finishes or is abandoned.
   *
   * @return true if it finished or was abandoned within the time (0 waits forever)
   */
  public boolean awaitDone(long timeoutMillis) throws InterruptedException {
    long deadline = timeoutMillis > 0 ? System.currentTimeMillis() + timeoutMillis : Long.MAX_VALUE;
    while (isActive()) {
      long remaining = deadline - System.currentTimeMillis();
      if (remaining <= 0) {
        return false;
      }
      join(Math.min(remaining, 500L));
    }
    return true;
  }

  /** The exception that ended the run abnormally, or null. */
  public Throwable getFailure() {
    return failure;
  }

  @Override
  public String toString() {
    return testType + " (" + testFile + ")";
  }
}
