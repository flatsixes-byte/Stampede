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

import java.util.Date;

import org.stressframework.schedule.PersistentStressJob;
import org.stressframework.schedule.ScheduleStressTester;

/**
 * A scheduled tester that simply reports each firing - a template for
 * periodic checks run alongside load (e.g. "every 5 minutes, verify the
 * row count is still growing").
 */
public class SampleScheduleTester extends ScheduleStressTester {

  public static final String TEST_TYPE = "SampleSchedule";

  @Override
  public String getTestType() {
    return TEST_TYPE;
  }

  @Override
  protected Class<? extends org.quartz.Job> getJobClass() {
    return PersistentStressJob.class;
  }

  @Override
  public void runTest() {
    Object runs = dataMap == null ? null : dataMap.get(PersistentStressJob.RUN_COUNT);
    String msg = "SampleScheduleTester fired at " + new Date() + " (previous runs: " + (runs == null ? 0 : runs) + ")";
    message(msg);
    logMessage(msg);
  }
}
