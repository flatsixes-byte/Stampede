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
package org.stressframework.results;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ResultsLogEntryTest {

  @Test
  void elapsedTimesAreZeroUntilStoppedThenNonNegative() throws Exception {
    ResultsLogEntry entry = new ResultsLogEntry("t");
    Thread.sleep(5);
    entry.startTimer();
    assertEquals(0, entry.getElapsedRunTime());
    assertEquals(0, entry.getElapsedTotalTime());
    Thread.sleep(20);
    entry.stopTimer();
    long run = entry.getElapsedRunTime();
    long total = entry.getElapsedTotalTime();
    assertTrue(run >= 20 && run < 2000, "run " + run);
    assertTrue(total >= run + 5, "total " + total + " run " + run);
  }

  @Test
  void instantOperationsAreNeverNegative() {
    for (int i = 0; i < 100_000; i++) {
      ResultsLogEntry entry = new ResultsLogEntry("t");
      entry.startTimer();
      entry.stopTimer();
      assertTrue(entry.getElapsedRunTime() >= 0 && entry.getElapsedTotalTime() >= 0);
    }
  }
}
