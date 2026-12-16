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

import org.quartz.Job;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;

import org.stressframework.core.StressTester;
import org.stressframework.core.TestData;
import org.stressframework.core.TesterRegistry;

/**
 * The Quartz job behind every scheduled test: on each firing it creates
 * the tester named in the config file and runs it once.
 */
public class StressJob implements Job {

  /** Job data key holding the test config file name. */
  public static final String TEST_DATA_FILENAME = "quartz.test_data.filename";
  /** Job data key holding the schedule's position in the stress config. */
  public static final String POSITION = "quartz.test_data.position";

  @Override
  public void execute(JobExecutionContext context) throws JobExecutionException {
    JobDataMap dataMap = context.getJobDetail().getJobDataMap();
    String testDataFile = dataMap.getString(TEST_DATA_FILENAME);
    int position = dataMap.containsKey(POSITION) ? dataMap.getInt(POSITION) : 0;

    StressTester tester;
    try {
      String testType = new TestData(testDataFile).getTestType();
      tester = TesterRegistry.newTester(testType);
      tester.initialize(tester.getTestDataInstance(testDataFile), "sched-" + position);
    } catch (Exception e) {
      throw new JobExecutionException("unable to set up scheduled test " + testDataFile, e);
    }

    if (tester instanceof SchedulableStressTester) {
      ((SchedulableStressTester) tester).setJobData(dataMap);
    }

    try {
      tester.runTest();
    } catch (Exception e) {
      System.out.println("StressJob.execute: scheduled test " + testDataFile + " failed:");
      e.printStackTrace();
      throw new JobExecutionException(e);
    }
  }
}
