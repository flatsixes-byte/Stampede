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

import org.stressframework.core.IterativeStressTester;

/**
 * A self-contained tester that simulates an operation - no system under test
 * required. Use it to try out the framework, its control port and telemetry,
 * or as a template for a new tester.
 *
 * <p>Parameters: {@code min-latency-ms} (default 5), {@code max-latency-ms}
 * (default 50), {@code failure-rate} (0.0 - 1.0, default 0).
 */
public class SleepTester extends IterativeStressTester {

  public static final String TEST_TYPE = "SleepTester";

  private long minLatency;
  private long maxLatency;
  private double failureRate;

  @Override
  public String getTestType() {
    return TEST_TYPE;
  }

  @Override
  protected void setUp() {
    minLatency = testData.getLongParameter("min-latency-ms", 5);
    maxLatency = Math.max(minLatency, testData.getLongParameter("max-latency-ms", 50));
    failureRate = Double.parseDouble(testData.getParameter("failure-rate", "0"));
  }

  @Override
  protected boolean runIteration(long iteration) throws InterruptedException {
    ThreadLocalRandom r = ThreadLocalRandom.current();
    Thread.sleep(minLatency + (maxLatency > minLatency ? r.nextLong(maxLatency - minLatency + 1) : 0));
    return r.nextDouble() >= failureRate;
  }
}
