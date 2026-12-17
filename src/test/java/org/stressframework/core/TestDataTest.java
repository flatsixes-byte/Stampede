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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.stressframework.TestFiles;

class TestDataTest {

  @TempDir
  Path dir;

  @Test
  void readsCommonElementsAndParameters() throws Exception {
    String file = TestFiles.write(dir, "t.xml",
        "<stresstest>\n"
            + "  <testtype perf='true'>SleepTester</testtype>\n"
            + "  <numloops>3</numloops>\n"
            + "  <iterations>50</iterations>\n"
            + "  <duration>10</duration>\n"
            + "  <rate>2.5</rate>\n"
            + "  <sleeptime>7</sleeptime>\n"
            + "  <maxtime>2.5</maxtime>\n"
            + "  <max-backlog>50</max-backlog>\n"
            + "  <toscreen>false</toscreen>\n"
            + "  <logoption>failures</logoption>\n"
            + "  <outputfile>out.txt</outputfile>\n"
            + "  <request_time_limit><min>100</min><max>200</max></request_time_limit>\n"
            + "  <parameters><param name='url'>http://x/</param><threads>4</threads></parameters>\n"
            + "  <custom>value</custom>\n"
            + "</stresstest>");
    TestData d = new TestData(file);
    assertEquals("SleepTester", d.getTestType());
    assertTrue(d.getIsPerfTest());
    assertEquals(3, d.getNumOfLoops());
    assertEquals(50, d.getIterations());
    assertEquals(10, d.getDurationSeconds());
    assertEquals(2.5, d.getRate());
    assertEquals(7, d.getMaxSleepTime());
    assertEquals(2500, d.getMaxTimeMillis());
    assertEquals(50, d.getMaxBacklog());
    assertEquals(false, d.getToScreen());
    assertEquals("failures", d.getLogOption());
    assertEquals("out.txt", d.getOutputFileName());
    assertEquals("http://x/", d.getParameter("url"));
    assertEquals(4, d.getIntParameter("threads", 0));
    assertEquals("value", d.getParameter("custom"));
    assertEquals("dflt", d.getParameter("missing", "dflt"));
    int limit = d.getRandomRequestTimeLimit();
    assertTrue(limit >= 100 && limit <= 200);
  }
}
