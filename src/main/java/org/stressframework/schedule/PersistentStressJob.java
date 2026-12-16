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

import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.quartz.PersistJobDataAfterExecution;

/**
 * A scheduled job whose data map survives between firings, and which never
 * overlaps with itself. Records the first and last run times (epoch millis)
 * so a tester can, for example, check only what changed since its last run.
 */
@PersistJobDataAfterExecution
@DisallowConcurrentExecution
public class PersistentStressJob extends StressJob {

  public static final String LAST_TIME_RUN = "lastRun";
  public static final String FIRST_TIME_RUN = "firstRun";
  public static final String RUN_COUNT = "runCount";

  @Override
  public void execute(JobExecutionContext context) throws JobExecutionException {
    JobDataMap dataMap = context.getJobDetail().getJobDataMap();
    long now = System.currentTimeMillis();
    if (!dataMap.containsKey(FIRST_TIME_RUN)) {
      System.out.println("PersistentStressJob:  " + context.getJobDetail().getKey() + " running for first time");
      dataMap.put(FIRST_TIME_RUN, now);
    }
    try {
      super.execute(context);
    } finally {
      dataMap.put(LAST_TIME_RUN, now);
      dataMap.put(RUN_COUNT, dataMap.containsKey(RUN_COUNT) ? dataMap.getLong(RUN_COUNT) + 1 : 1L);
    }
  }
}
