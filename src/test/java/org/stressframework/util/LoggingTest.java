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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.logging.Level;

import org.junit.jupiter.api.Test;

class LoggingTest {

  @Test
  void changesALibrarysLogLevelWhileRunning() throws Exception {
    Logging.configure();
    // as the MongoDB driver logs: through SLF4J
    org.slf4j.Logger driver = org.slf4j.LoggerFactory.getLogger("org.mongodb.driver.protocol.command");
    assertFalse(driver.isDebugEnabled(), "WARNING by default");

    PrintStream err = System.err;
    ByteArrayOutputStream captured = new ByteArrayOutputStream();
    System.setErr(new PrintStream(captured, true, "UTF-8"));
    try {
      driver.debug("hidden");
      Logging.setLevel("org.mongodb.driver", Level.FINE); // the parent: children follow
      assertTrue(driver.isDebugEnabled(), "turned up mid-run");
      driver.debug("Command \"find\" succeeded in 1.2 ms");
      Logging.setLevel("org.mongodb.driver", Level.WARNING);
      driver.debug("hidden again");
    } finally {
      System.setErr(err);
    }
    String out = captured.toString("UTF-8");
    assertTrue(out.contains("[FINE] org.mongodb.driver.protocol.command - Command \"find\" succeeded"), out);
    assertFalse(out.contains("hidden"), out);
    assertEquals("WARNING", Logging.changedLevels().get("org.mongodb.driver"));

    Logging.setLevel("org.example.parent", Level.FINE);
    assertEquals("FINE", Logging.effectiveLevel("org.example.parent.child"), "children follow their parent");
    assertEquals("WARNING", Logging.effectiveLevel("org.example.other"), "the root's level otherwise");
    assertEquals("FINE", Logging.explicitLevels().get("org.example.parent"));
  }
}
