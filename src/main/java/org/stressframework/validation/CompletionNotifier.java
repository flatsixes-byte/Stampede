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
package org.stressframework.validation;

/**
 * Lets a tester wait for an asynchronous validation to finish and read its
 * result, along with how long it waited in the queue and how long it ran.
 */
public class CompletionNotifier {

  private final long createMillis = System.currentTimeMillis();
  private volatile long startMillis = createMillis;
  private volatile long finishMillis = 0L;
  private boolean finished = false;
  private boolean result = false;

  /** Called when the validator actually starts running. */
  public void startProcessing() {
    startMillis = System.currentTimeMillis();
  }

  public synchronized void notifyComplete(boolean passed) {
    result = passed;
    finished = true;
    finishMillis = System.currentTimeMillis();
    notifyAll();
  }

  public synchronized boolean isFinished() {
    return finished;
  }

  public synchronized boolean getResult() {
    return result;
  }

  /** Blocks until complete. */
  public synchronized boolean awaitCompletion() throws InterruptedException {
    while (!finished) {
      wait();
    }
    return result;
  }

  /**
   * Blocks until complete or the timeout expires.
   *
   * @return true if completion happened within the timeout
   */
  public synchronized boolean awaitCompletion(long timeoutMillis) throws InterruptedException {
    long deadline = System.currentTimeMillis() + timeoutMillis;
    while (!finished) {
      long remaining = deadline - System.currentTimeMillis();
      if (remaining <= 0) {
        return false;
      }
      wait(remaining);
    }
    return true;
  }

  /** Time spent running, in milliseconds (0 until finished). */
  public long getRunMillis() {
    return finishMillis == 0L ? 0L : finishMillis - startMillis;
  }

  /** Time from creation to finish, in milliseconds (0 until finished). */
  public long getTotalMillis() {
    return finishMillis == 0L ? 0L : finishMillis - createMillis;
  }
}
