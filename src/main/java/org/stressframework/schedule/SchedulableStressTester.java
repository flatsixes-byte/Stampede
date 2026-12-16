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

import org.quartz.JobDataMap;
import org.quartz.JobDetail;
import org.quartz.Trigger;

import org.stressframework.core.LoadableStressTester;
import org.stressframework.core.TestData;

/**
 * A tester that runs on a schedule (fixed interval or cron) rather than
 * continuously on a load thread. Typical uses: periodic consistency checks,
 * backups or index rebuilds run while load is applied, or a heartbeat.
 */
public interface SchedulableStressTester extends LoadableStressTester {

  /** The Quartz job that will run this tester for the given config file. */
  JobDetail makeJobDetail(String inputFile, int position);

  /** When the job fires, from the tester's config. Null if no schedule is configured. */
  Trigger makeTrigger(TestData testData, int position);

  /** Receives the job's data map before {@code runTest()} on each firing. */
  void setJobData(JobDataMap dataMap);
}
