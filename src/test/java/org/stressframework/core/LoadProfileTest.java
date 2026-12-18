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
package org.stressframework.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Random;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;

class LoadProfileTest {

  private static LoadProfile profile(String xml) throws Exception {
    Element e = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))).getDocumentElement();
    return LoadProfile.fromElement(e);
  }

  private static final String RAMP = "<load arrivals='even'>"
      + "<stage duration='10' rate='100'/>"        // 0-10 s: 100/s
      + "<stage duration='1m' to-rate='700'/>"     // 10-70 s: 100 -> 700/s
      + "<stage duration='0.5m' rate='0'/>"        // 70-100 s: pause
      + "<stage duration='5s' rate='50' to-rate='0'/>" // 100-105 s: 50 -> 0
      + "</load>";

  @Test
  void readsStagesAndRates() throws Exception {
    LoadProfile p = profile(RAMP);
    assertEquals(LoadProfile.Arrivals.EVEN, p.getArrivals());
    assertEquals(4, p.getStageCount());
    assertEquals(105, p.getTotalSeconds(), 1e-9);
    assertEquals(100, p.rateAt(5), 1e-9);
    assertEquals(400, p.rateAt(40), 1e-9, "halfway up the ramp");
    assertEquals(0, p.rateAt(80), 1e-9);
    assertEquals(25, p.rateAt(102.5), 1e-9);
    assertEquals(-1, p.rateAt(105), 1e-9);
    assertEquals(1, p.stageAt(10));
    assertEquals("stage 2 of 4: ramp 100 to 700/s for 1m", p.describe(1));
    assertEquals("100>700/s", p.label(1));
    assertEquals(LoadProfile.Arrivals.POISSON, profile("<load><stage duration='1' rate='1'/></load>").getArrivals());
  }

  @Test
  void advanceFindsWhenTheExpectedOperationsAreDone() throws Exception {
    LoadProfile p = profile(RAMP);
    assertEquals(0.01, p.advance(0, 1), 1e-9);
    assertEquals(10, p.advance(0, 1000), 1e-9, "the first stage holds 1000 operations");
    // the ramp holds (100 + 700) / 2 * 60 = 24000: halfway through its operations is not halfway in time
    assertEquals(10 + 60 * (Math.sqrt(0.5 * (100 * 100 + 700 * 700)) - 100) / 600, p.advance(10, 12000), 1e-6);
    assertEquals(100.0 + 5 - Math.sqrt(5 * 5 * (1 - 100.0 / 125)), p.advance(70, 100), 1e-6,
        "the pause has no operations; the last stage holds 125");
    assertEquals(Double.POSITIVE_INFINITY, p.advance(0, 1_000_000));
    LoadProfile fromZero = profile("<load><stage duration='10' rate='0' to-rate='100'/></load>");
    assertEquals(Math.sqrt(2 * 1 / 10.0), fromZero.advance(0, 1), 1e-9, "a ramp from 0 starts promptly");
  }

  @Test
  void aSearchStepsTheRateUp() throws Exception {
    LoadProfile p = profile("<load><search start='100' step='100' step-duration='30s' max-rate='450'/></load>");
    assertEquals(4, p.getStageCount(), "100, 200, 300, 400: 500 is over max-rate");
    assertEquals(400, p.stageRate(3), 1e-9);
    assertEquals(90, p.stageStart(3), 1e-9);
    assertEquals(120, p.getTotalSeconds(), 1e-9);
    assertEquals(5, p.getSearch().getSettleSeconds(), 1e-9, "a fifth of the step, at most 5 s");

    LoadProfile pct = profile("<load><search start='500' step='50%' step-duration='10s' settle='1s'"
        + " max-rate='2000'/></load>");
    assertEquals(4, pct.getStageCount(), "500, 750, 1125, 1688");
    assertEquals(1688, pct.stageRate(3), 1e-9, "percentage steps are rounded to whole rates");
    assertEquals(1, pct.getSearch().getSettleSeconds(), 1e-9);
    assertTrue(pct.getSearch().toString().contains("50% higher each 10s, up to 2000/s"), pct.getSearch().toString());
    assertNull(profile("<load><stage duration='1' rate='5'/></load>").getSearch());
  }

  @Test
  void rejectsBadSearches() {
    assertThrows(IllegalArgumentException.class, () -> profile("<load><search start='100' step-duration='5s' max-rate='200'/></load>"));
    assertThrows(IllegalArgumentException.class, () -> profile("<load><search start='300' step='1' step-duration='5s' max-rate='200'/></load>"));
    assertThrows(IllegalArgumentException.class, () -> profile("<load><search start='1' step='1' step-duration='5s' settle='5s' max-rate='2'/></load>"));
    assertThrows(IllegalArgumentException.class, () -> profile("<load><search start='1' step='1' step-duration='1s' max-rate='5000'/></load>"),
        "more than 1000 steps");
    assertThrows(IllegalArgumentException.class, () -> profile("<load><search start='1' step='1' step-duration='5s' max-rate='2'/>"
        + "<stage duration='1' rate='1'/></load>"));
  }

  @Test
  void rejectsBadProfiles() {
    assertThrows(IllegalArgumentException.class, () -> profile("<load/>"));
    assertThrows(IllegalArgumentException.class, () -> profile("<load arrivals='bursty'><stage duration='1' rate='1'/></load>"));
    assertThrows(IllegalArgumentException.class, () -> profile("<load><stage rate='1'/></load>"));
    assertThrows(IllegalArgumentException.class, () -> profile("<load><stage duration='1'/></load>"));
    assertThrows(IllegalArgumentException.class, () -> profile("<load><stage duration='1' rate='-5'/></load>"));
    assertThrows(IllegalArgumentException.class, () -> profile("<load><step duration='1' rate='5'/></load>"));
  }

  /** Claims every start of a schedule as if no time passed, returning the starts in seconds. */
  private static double[] starts(LoadSchedule s) {
    java.util.List<Double> out = new java.util.ArrayList<>();
    long t0 = 1_000_000_000L;
    LoadSchedule.Claim c;
    while (!(c = s.claim(t0, -1)).end) {
      out.add((c.startNanos - t0) / 1e9);
    }
    return out.stream().mapToDouble(Double::doubleValue).toArray();
  }

  @Test
  void evenScheduleDeliversTheProfile() throws Exception {
    LoadSchedule s = new LoadSchedule(profile(RAMP));
    double[] t = starts(s);
    // 1000 + 24000 + 0 + 125, give or take the last one
    assertEquals(25125, t.length, 1);
    assertEquals(0, t[0], 1e-9);
    assertEquals(0.01, t[1], 1e-9);
    long inPause = java.util.Arrays.stream(t).filter(x -> x > 70.001 && x < 99.999).count();
    assertEquals(0, inPause);
    assertTrue(s.isFinished());
  }

  @Test
  void poissonScheduleAveragesTheRate() throws Exception {
    LoadSchedule s = new LoadSchedule(profile("<load><stage duration='100' rate='200'/></load>"), new Random(42));
    double[] t = starts(s);
    assertEquals(20000, t.length, 600, "about 200/s for 100 s");
    double[] gaps = new double[t.length - 1];
    for (int i = 1; i < t.length; i++) {
      gaps[i - 1] = t[i] - t[i - 1];
    }
    java.util.Arrays.sort(gaps);
    // exponential gaps with mean 5 ms: the median is ln 2 * 5 ms
    assertEquals(Math.log(2) * 0.005, gaps[gaps.length / 2], 0.0004);
  }

  @Test
  void reportsStagesAndSkipsAnOldBacklog() throws Exception {
    LoadSchedule s = new LoadSchedule(profile("<load arrivals='even'><stage duration='10' rate='100'/>"
        + "<stage duration='10' rate='10'/></load>"));
    long t0 = 1_000_000_000L;
    LoadSchedule.Claim first = s.claim(t0, -1);
    assertEquals(0, first.newStage);
    assertEquals(-1, s.claim(t0, -1).newStage);
    // 5 s later with max-backlog 10: starts more than 11 operations late are skipped
    LoadSchedule.Claim late = s.claim(t0 + 5_000_000_000L, 10);
    assertEquals(500 - 2 - 11, late.skipped, 1);
    assertEquals(0, late.behindSeconds, "about 0.11 s behind after skipping: under the 1 s report limit");
    // 3 s later with no backlog limit: well behind, and reported
    LoadSchedule.Claim behind = s.claim(t0 + 8_000_000_000L, -1);
    assertEquals(0, behind.skipped);
    assertEquals(8 - 4.91, behind.behindSeconds, 0.02, "the start after the skip was at 4.91 s");
    assertEquals(0, s.claim(t0 + 8_000_000_000L, -1).behindSeconds, "reported at most every 10 s");
    // 15 s in: into the second stage
    LoadSchedule.Claim second = s.claim(t0 + 15_000_000_000L, 0);
    assertEquals(1, second.newStage);
    assertFalse(s.isFinished());
  }

  @Test
  void sleepUntilIsNotLate() throws Exception {
    long worst = 0;
    for (int i = 0; i < 20; i++) {
      long target = System.nanoTime() + 5_000_000L;
      IterativeStressTester.sleepUntil(target);
      long late = System.nanoTime() - target;
      assertTrue(late >= 0, "never early");
      worst = Math.max(worst, late);
    }
    // a plain 5 ms sleep can wake a millisecond or more late; allow for a busy build machine
    assertTrue(worst < 3_000_000L, "worst lateness " + worst / 1e6 + " ms");
  }
}
