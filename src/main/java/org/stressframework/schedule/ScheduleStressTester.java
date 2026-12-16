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

import java.util.Date;

import org.quartz.CronScheduleBuilder;
import org.quartz.DateBuilder;
import org.quartz.Job;
import org.quartz.JobBuilder;
import org.quartz.JobDataMap;
import org.quartz.JobDetail;
import org.quartz.SimpleScheduleBuilder;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;

import org.stressframework.core.StressTester;
import org.stressframework.core.TestData;

/**
 * Base class for scheduled testers. Subclasses implement
 * {@link #getTestType()} and {@link #runTest()}; each firing creates a
 * fresh tester instance, so per-firing state belongs in fields and
 * cross-firing state in the job data map (see {@link PersistentStressJob}).
 */
public abstract class ScheduleStressTester extends StressTester implements SchedulableStressTester {

  public static final String JOB_GROUP = "StressGroup";

  protected JobDataMap dataMap;

  @Override
  public TestData getTestDataInstance(String fileName) throws Exception {
    return new ScheduleTestData(fileName);
  }

  /** The job class to run; override to return {@link PersistentStressJob}. */
  protected Class<? extends Job> getJobClass() {
    return StressJob.class;
  }

  protected String identity(int position) {
    return getTestType() + "-" + position;
  }

  @Override
  public JobDetail makeJobDetail(String inputFile, int position) {
    JobDetail detail = JobBuilder.newJob(getJobClass())
        .withIdentity(identity(position), JOB_GROUP)
        .build();
    detail.getJobDataMap().put(StressJob.TEST_DATA_FILENAME, inputFile);
    detail.getJobDataMap().put(StressJob.POSITION, position);
    return detail;
  }

  @Override
  public Trigger makeTrigger(TestData testData, int position) {
    if (!(testData instanceof ScheduleTestData)) {
      return null;
    }
    ScheduleTestData sched = (ScheduleTestData) testData;
    TriggerBuilder<Trigger> builder = TriggerBuilder.newTrigger().withIdentity(identity(position), JOB_GROUP);

    if (sched.getInterval() > 0) {
      Date start = sched.getStartDelaySeconds() >= 0
          ? DateBuilder.futureDate(sched.getStartDelaySeconds(), DateBuilder.IntervalUnit.SECOND)
          : DateBuilder.nextGivenMinuteDate(null, 1);
      SimpleScheduleBuilder schedule = SimpleScheduleBuilder.simpleSchedule()
          .withIntervalInSeconds(sched.getInterval());
      if (sched.getRepeatCount() >= 0) {
        schedule.withRepeatCount(sched.getRepeatCount());
      } else {
        schedule.repeatForever();
      }
      return builder.startAt(start).withSchedule(schedule).build();
    }
    if (sched.getCronString() != null) {
      return builder.withSchedule(CronScheduleBuilder.cronSchedule(sched.getCronString())).build();
    }
    return null;
  }

  @Override
  public void setJobData(JobDataMap dataMap) {
    this.dataMap = dataMap;
  }
}
