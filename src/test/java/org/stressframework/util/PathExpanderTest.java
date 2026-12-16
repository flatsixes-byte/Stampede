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
package org.stressframework.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class PathExpanderTest {

  @AfterEach
  void clear() {
    System.clearProperty("STRESS_HOME");
    System.clearProperty("QA_HOME");
    System.clearProperty("my.dir");
  }

  @Test
  void expandsBracedVariablesFromSystemProperties() {
    System.setProperty("my.dir", "/data");
    assertEquals("/data/tests/a.xml", PathExpander.expand("${my.dir}/tests/a.xml"));
  }

  @Test
  void leavesUnknownVariablesAlone() {
    assertEquals("${no.such.var}/x", PathExpander.expand("${no.such.var}/x"));
  }

  @Test
  void expandsLegacyBareTokens() {
    System.setProperty("QA_HOME", "/qa");
    assertEquals("/qa/stress/connectInfo.xml", PathExpander.expand("QA_HOME/stress/connectInfo.xml"));
  }

  @Test
  void stressHomeFallsBackToQaHome() {
    System.setProperty("QA_HOME", "/qa");
    assertEquals("/qa/x", PathExpander.expand("STRESS_HOME/x"));
  }

  @Test
  void missingLegacyTokenDoesNotThrow() {
    assertEquals("QA_TESTDATA/x", PathExpander.expand("QA_TESTDATA/x"));
  }
}
