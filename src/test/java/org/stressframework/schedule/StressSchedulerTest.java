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
package org.stressframework.schedule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.stressframework.TestFiles;

class StressSchedulerTest {

  /** Counts firings; referenced in the config by its class name. */
  public static class CountingTester extends ScheduleStressTester {
    static final AtomicInteger FIRINGS = new AtomicInteger();

    @Override
    public String getTestType() {
      return "CountingScheduleTester";
    }

    @Override
    public void runTest() {
      FIRINGS.incrementAndGet();
    }
  }

  @TempDir
  Path dir;

  @Test
  void intervalTriggerFiresTheConfiguredNumberOfTimes() throws Exception {
    String file = TestFiles.write(dir, "sched.xml",
        "<stresstest>\n"
            + "  <testtype>" + CountingTester.class.getName() + "</testtype>\n"
            + "  <trigger><interval>1</interval><repeat>1</repeat><start-delay>0</start-delay></trigger>\n"
            + "</stresstest>");
    StressScheduler scheduler = new StressScheduler(2);
    try {
      assertTrue(scheduler.schedule(file, 0));
      scheduler.start();
      long deadline = System.currentTimeMillis() + 5000;
      while (CountingTester.FIRINGS.get() < 2 && System.currentTimeMillis() < deadline) {
        Thread.sleep(50);
      }
      Thread.sleep(1200); // make sure no extra firing happens
      assertEquals(2, CountingTester.FIRINGS.get());
    } finally {
      scheduler.shutdown(true);
    }
  }
}
