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

  public TestRunner(String testFile, int position) {
    this(testFile, position, 1);
  }

  public TestRunner(String testFile, int position, int loops) {
    super("stress-" + position);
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
        System.out.println("Thread #" + position + ": finished loop #" + (i + 1) + " of " + testType);
      }
    } catch (Throwable e) {
      failure = e;
      System.out.println("Thread #" + position + " (" + testFile + ") failed: " + e);
      e.printStackTrace();
    } finally {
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

  /** The exception that ended the run abnormally, or null. */
  public Throwable getFailure() {
    return failure;
  }

  @Override
  public String toString() {
    return testType + " (" + testFile + ")";
  }
}
