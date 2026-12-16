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

import java.util.Properties;

import org.quartz.JobDetail;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.Trigger;
import org.quartz.impl.StdSchedulerFactory;

import org.stressframework.core.StressTester;
import org.stressframework.core.TestData;
import org.stressframework.core.TesterRegistry;

/** Owns the Quartz scheduler that runs the {@code <schedule-tests>} of a stress config. */
public class StressScheduler {

  public static final int DEFAULT_THREAD_COUNT = 10;

  private final Scheduler scheduler;

  public StressScheduler() throws SchedulerException {
    this(DEFAULT_THREAD_COUNT);
  }

  public StressScheduler(int threadCount) throws SchedulerException {
    Properties p = new Properties();
    p.setProperty("org.quartz.scheduler.instanceName", "StressScheduler-" + System.identityHashCode(this));
    p.setProperty("org.quartz.threadPool.class", "org.quartz.simpl.SimpleThreadPool");
    p.setProperty("org.quartz.threadPool.threadCount", Integer.toString(threadCount));
    p.setProperty("org.quartz.jobStore.class", "org.quartz.simpl.RAMJobStore");
    p.setProperty("org.quartz.scheduler.skipUpdateCheck", "true");
    scheduler = new StdSchedulerFactory(p).getScheduler();
  }

  public void start() throws SchedulerException {
    scheduler.start();
  }

  /**
   * Schedules the tester described by a config file.
   *
   * @return true if the test was scheduled
   */
  public boolean schedule(String inputFile, int position) {
    try {
      String testType = new TestData(inputFile).getTestType();
      StressTester tester = TesterRegistry.newTester(testType);
      if (!(tester instanceof SchedulableStressTester)) {
        System.out.println("StressScheduler: testType is not schedulable:  " + testType);
        return false;
      }
      SchedulableStressTester sched = (SchedulableStressTester) tester;
      TestData data = tester.getTestDataInstance(inputFile);
      tester.initialize(data, "sched-" + position);
      Trigger trigger = sched.makeTrigger(data, position);
      if (trigger == null) {
        System.out.println("StressScheduler: no <trigger> interval or crontab in " + inputFile);
        return false;
      }
      JobDetail detail = sched.makeJobDetail(inputFile, position);
      scheduler.scheduleJob(detail, trigger);
      System.out.println("scheduled test " + inputFile + " first firing at " + trigger.getStartTime());
      return true;
    } catch (Exception e) {
      System.out.println("unable to schedule " + inputFile + ": " + e);
      e.printStackTrace();
      return false;
    }
  }

  /** @param waitForJobs wait for running jobs to finish */
  public void shutdown(boolean waitForJobs) {
    try {
      if (!scheduler.isShutdown()) {
        scheduler.shutdown(waitForJobs);
      }
    } catch (SchedulerException e) {
      e.printStackTrace();
    }
  }

  public Scheduler getScheduler() {
    return scheduler;
  }
}
