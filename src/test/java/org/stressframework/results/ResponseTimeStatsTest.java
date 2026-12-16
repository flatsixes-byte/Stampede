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

class ResponseTimeStatsTest {

  @Test
  void computesCountsAndPercentiles() {
    ResponseTimeStats stats = new ResponseTimeStats();
    for (int i = 1; i <= 100; i++) {
      stats.record("op", i, i % 10 != 0);
    }
    ResponseTimeStats.Summary s = stats.summary("op");
    assertEquals(100, s.count);
    assertEquals(10, s.failures);
    assertEquals(1, s.min);
    assertEquals(100, s.max);
    assertEquals(50.5, s.mean, 0.001);
    assertEquals(50, s.p50);
    assertEquals(90, s.p90);
    assertEquals(99, s.p99);
    assertTrue(s.throughputPerSecond > 0);
  }

  @Test
  void reservoirKeepsMemoryBounded() {
    ResponseTimeStats stats = new ResponseTimeStats(100);
    for (int i = 0; i < 100_000; i++) {
      stats.record("op", 5, true);
    }
    ResponseTimeStats.Summary s = stats.summary("op");
    assertEquals(100_000, s.count);
    assertEquals(5, s.p99);
  }
}
