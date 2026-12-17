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
package org.stressframework.examples;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

import org.stressframework.core.IterativeStressTester;

/**
 * A self-contained tester that simulates an operation - no system under test
 * required. Use it to try out the framework, its control port and telemetry,
 * or as a template for a new tester.
 *
 * <p>Parameters: {@code min-latency-ms} (default 5), {@code max-latency-ms}
 * (default 50), {@code failure-rate} (0.0 - 1.0, default 0).
 *
 * <p>It can also stall on purpose, to show the stall watchdog at work:
 * {@code stall-after} (the iteration that hangs; unset = never),
 * {@code stall-seconds} (how long it hangs, default 60),
 * {@code stall-ignores-interrupt} (default true: keeps hanging when
 * interrupted, like a blocking socket read, so the thread is abandoned) and
 * {@code stall-limit} (most stalls in the whole run, across every thread
 * using this tester, default 1).
 */
public class SleepTester extends IterativeStressTester {

  public static final String TEST_TYPE = "SleepTester";

  private long minLatency;
  private long maxLatency;
  private double failureRate;
  private long stallAfter;
  private long stallMillis;
  private boolean stallIgnoresInterrupt;
  private int stallLimit;

  private static final AtomicInteger STALLS = new AtomicInteger();

  /** Resets the run-wide stall count (for tests). */
  public static void resetStallCount() {
    STALLS.set(0);
  }

  @Override
  public String getTestType() {
    return TEST_TYPE;
  }

  @Override
  protected void setUp() {
    minLatency = testData.getLongParameter("min-latency-ms", 5);
    maxLatency = Math.max(minLatency, testData.getLongParameter("max-latency-ms", 50));
    failureRate = Double.parseDouble(testData.getParameter("failure-rate", "0"));
    stallAfter = testData.getLongParameter("stall-after", -1);
    stallMillis = Math.round(Double.parseDouble(testData.getParameter("stall-seconds", "60")) * 1000);
    stallIgnoresInterrupt = testData.getBooleanParameter("stall-ignores-interrupt", true);
    stallLimit = testData.getIntParameter("stall-limit", 1);
  }

  @Override
  protected boolean runIteration(long iteration) throws InterruptedException {
    if (iteration == stallAfter && STALLS.incrementAndGet() <= stallLimit) {
      stall();
    }
    ThreadLocalRandom r = ThreadLocalRandom.current();
    Thread.sleep(minLatency + (maxLatency > minLatency ? r.nextLong(maxLatency - minLatency + 1) : 0));
    return r.nextDouble() >= failureRate;
  }

  /** Hangs for stall-seconds, on purpose. */
  private void stall() throws InterruptedException {
    message("stalling on purpose for " + stallMillis / 1000.0 + " s (stall-after)");
    long end = System.currentTimeMillis() + stallMillis;
    long left;
    while ((left = end - System.currentTimeMillis()) > 0) {
      try {
        Thread.sleep(left);
      } catch (InterruptedException e) {
        if (!stallIgnoresInterrupt) {
          throw e;
        }
        // like a blocking socket read: the interrupt does not end it
      }
    }
  }
}
