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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;

class SloTest {

  /** 100 operations of 1..100 ms, every tenth failed. */
  private static ResponseTimeStats stats() {
    ResponseTimeStats stats = new ResponseTimeStats();
    for (int i = 1; i <= 100; i++) {
      stats.record("db.read", i, i % 10 != 0);
      stats.record("db.write", 2, true);
    }
    return stats;
  }

  private static Element element(String xml) throws Exception {
    return DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))).getDocumentElement();
  }

  @Test
  void passesAndFailsEachLimit() {
    List<Slo.SloResult> r = new Slo("db.read").limit("p99-ms", "100").limit("p50-ms", "10")
        .limit("error-rate", "10%").limit("max-failures", "9").check(stats().summaries());
    assertEquals(4, r.size());
    assertTrue(r.get(0).passed, r.get(0).toString());
    assertFalse(r.get(1).passed, r.get(1).toString());
    assertEquals("50.0 ms", r.get(1).actual);
    assertTrue(r.get(2).passed, "exactly at the limit passes: " + r.get(2));
    assertFalse(r.get(3).passed, r.get(3).toString());
    assertFalse(Slo.allPassed(r));
  }

  @Test
  void aWildcardChecksEveryMatchingOperation() {
    List<Slo.SloResult> r = new Slo("db.*").limit("max-ms", "5").check(stats().summaries());
    assertEquals(2, r.size());
    assertEquals("db.read", r.get(0).operation);
    assertFalse(r.get(0).passed);
    assertEquals("db.write", r.get(1).operation);
    assertTrue(r.get(1).passed);
  }

  @Test
  void anOperationThatNeverRanFails() {
    List<Slo.SloResult> r = new Slo("db.raed").limit("p99-ms", "100").check(stats().summaries());
    assertEquals(1, r.size());
    assertFalse(r.get(0).passed);
    assertEquals("no such operation", r.get(0).actual);
  }

  @Test
  void minThroughputIsALowerLimit() {
    List<Slo.SloResult> r = new Slo("db.write").limit("min-throughput", "1000000").check(stats().summaries());
    assertFalse(r.get(0).passed, r.get(0).toString());
  }

  @Test
  void readsTheXmlForm() throws Exception {
    Slo slo = Slo.fromElement(element("<slo operation='db.read' p99.9-ms='200' error-rate='0.2'/>"));
    List<Slo.SloResult> r = slo.check(stats().summaries());
    assertEquals(2, r.size());
    assertTrue(r.stream().anyMatch(x -> x.metric.equals("p99.9-ms") && x.limit.equals("200 ms") && x.passed));
    assertTrue(r.stream().anyMatch(x -> x.metric.equals("error-rate") && x.limit.equals("20%") && x.passed));
    assertThrows(IllegalArgumentException.class, () -> Slo.fromElement(element("<slo operation='x'/>")));
    assertThrows(IllegalArgumentException.class, () -> Slo.fromElement(element("<slo operation='x' p98-ms='1'/>")));
    assertThrows(IllegalArgumentException.class, () -> Slo.fromElement(element("<slo p99-ms='1'/>")));
  }
}
