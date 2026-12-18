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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ResponseTimeStatsTest {

  // the histogram keeps 3 significant digits: within 0.1%
  private static final double PRECISION = 0.001;

  @Test
  void computesCountsAndPercentiles() {
    ResponseTimeStats stats = new ResponseTimeStats();
    for (int i = 1; i <= 100; i++) {
      stats.record("op", i, i % 10 != 0);
    }
    ResponseTimeStats.Summary s = stats.summary("op");
    assertEquals(100, s.count);
    assertEquals(10, s.failures);
    assertEquals(1, s.min, 0.0, "min and max are exact");
    assertEquals(100, s.max, 0.0);
    assertEquals(50.5, s.mean, 0.001);
    assertEquals(50, s.p50, 50 * PRECISION);
    assertEquals(90, s.p90, 90 * PRECISION);
    assertEquals(99, s.p99, 99 * PRECISION);
    assertEquals(100, s.p999, 100 * PRECISION);
    assertTrue(s.p999 <= s.max, "percentiles never exceed the exact max");
    assertFalse(s.isPaced());
    assertNull(s.response);
    assertTrue(s.throughputPerSecond > 0);
  }

  @Test
  void resolvesSubMillisecondTimes() {
    ResponseTimeStats stats = new ResponseTimeStats();
    stats.recordNanos("fast", 183_000L, -1L, true);   // 0.183 ms
    ResponseTimeStats.Summary s = stats.summary("fast");
    assertEquals(0.183, s.p50, 0.183 * PRECISION);
    assertEquals("0.183", ResponseTimeStats.formatMillis(s.p50));
  }

  @Test
  void p999SeesARareSlowOperation() {
    ResponseTimeStats stats = new ResponseTimeStats();
    for (int i = 0; i < 100_000; i++) {
      stats.record("op", i % 500 == 0 ? 500 : 2, true);   // 0.2% take 500 ms
    }
    ResponseTimeStats.Summary s = stats.summary("op");
    assertEquals(100_000, s.count);
    assertEquals(2, s.p99, 2 * PRECISION);
    assertEquals(500, s.p999, 500 * PRECISION, "the 0.2% tail shows at p99.9 but not at p99");
  }

  @Test
  void rateOperationsHeadlineResponseTimes() {
    ResponseTimeStats stats = new ResponseTimeStats();
    stats.recordNanos("paced", 2_000_000L, 300_000_000L, true);   // 2 ms call, waited behind a stall
    ResponseTimeStats.Summary s = stats.summary("paced");
    assertTrue(s.isPaced());
    assertEquals(300, s.p50, 300 * PRECISION, "headline is the response time");
    assertEquals(2, s.service.p50, 2 * PRECISION, "service time kept alongside");
    assertTrue(s.toString().contains("service p50=2.00"), s.toString());
  }

  @Test
  void anOperationNameSharedByPacedAndUnpacedTestsStaysConsistent() {
    // crud-mix.xml (no rate) and crud-mix-profile.xml (a load profile, far behind)
    // both name their operations mongo-mix
    ResponseTimeStats stats = new ResponseTimeStats();
    for (int i = 0; i < 90; i++) {
      stats.recordNanos("mongo-mix", 100_000L, -1L, true);              // 0.1 ms, unpaced
    }
    for (int i = 0; i < 10; i++) {
      stats.recordNanos("mongo-mix", 100_000L, 8_000_000_000L, true);   // 0.1 ms call, 8 s behind schedule
    }
    ResponseTimeStats.Summary s = stats.summary("mongo-mix");
    assertEquals(100, s.count);
    assertTrue(s.isPaced());
    assertEquals(0.1, s.p50, 0.001, "the median is over all 100 operations, not just the 10 paced ones");
    assertEquals(8000, s.p99, 10, "the paced ones' wait still shows at the top");
    assertEquals(0.1, s.service.p99, 0.001);
  }

  @Test
  void countsSkippedOperations() {
    ResponseTimeStats stats = new ResponseTimeStats();
    stats.record("op", 1, true);
    stats.recordSkipped("op", 12);
    ResponseTimeStats.Summary s = stats.summary("op");
    assertEquals(12, s.skipped);
    assertEquals(1, s.count, "skipped operations are not counted as run");
    assertTrue(s.toString().contains("skipped=12"), s.toString());
  }

  @Test
  void formatsToThreeSignificantFigures() {
    assertEquals("0", ResponseTimeStats.formatMillis(0));
    assertEquals("0.183", ResponseTimeStats.formatMillis(0.1834));
    assertEquals("4.27", ResponseTimeStats.formatMillis(4.271));
    assertEquals("12.4", ResponseTimeStats.formatMillis(12.43));
    assertEquals("2179", ResponseTimeStats.formatMillis(2179.4));
  }
}
