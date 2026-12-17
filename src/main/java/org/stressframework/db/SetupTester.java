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
package org.stressframework.db;

import java.util.ArrayList;
import java.util.List;

import org.w3c.dom.Element;

import org.stressframework.util.XmlUtils;

/**
 * Runs adapter commands once - create or drop the target, build indexes,
 * clear old data - typically from the stress config's
 * {@code setup-locations}, so the load does not start until the database
 * is ready and threads do not race to create the same objects.
 *
 * <pre>
 * &lt;stresstest&gt;
 *   &lt;testtype&gt;SetupTester&lt;/testtype&gt;
 *   &lt;adapter&gt;mongodb&lt;/adapter&gt;
 *   &lt;target&gt;orders&lt;/target&gt;
 *   &lt;commands&gt;
 *     &lt;command&gt;drop&lt;/command&gt;
 *     &lt;command&gt;create&lt;/command&gt;
 *   &lt;/commands&gt;
 *   &lt;parameters&gt;&lt;param name="continue-on-error"&gt;false&lt;/param&gt;&lt;/parameters&gt;
 * &lt;/stresstest&gt;
 * </pre>
 *
 * Commands are adapter-specific (see each adapter's documentation). Run it
 * again with different commands after a test to clean up. A failed command
 * makes the test throw, which stops a stress run during setup.
 */
public class SetupTester extends DatabaseTester {

  public static final String TEST_TYPE = "SetupTester";

  private final List<String> commands = new ArrayList<>();
  private boolean continueOnError;
  private String firstFailure;

  @Override
  public String getTestType() {
    return TEST_TYPE;
  }

  @Override
  protected boolean requiresTarget() {
    return false;
  }

  @Override
  protected void setUp() {
    for (Element list : testData.getElements("commands")) {
      for (Element c : XmlUtils.childElements(list, "command")) {
        String text = XmlUtils.getText(c);
        if (!text.isEmpty()) {
          commands.add(text);
        }
      }
    }
    if (commands.isEmpty()) {
      throw new IllegalArgumentException("SetupTester needs <commands> with at least one <command>");
    }
    continueOnError = testData.getBooleanParameter("continue-on-error", false);
  }

  @Override
  protected boolean runDatabaseIteration(long iteration) throws Exception {
    boolean allOk = true;
    for (String command : commands) {
      String text = generator.expand(command, iteration);
      try {
        boolean ok = timed("command", () -> {
          String result = adapter().execute(target, text);
          message("command '" + text + "': " + result);
          logMessage("thread " + threadName + " command '" + text + "': " + result);
          return true;
        });
        allOk &= ok;
      } catch (Exception e) {
        allOk = false;
        message("command '" + text + "' failed: " + e);
        if (firstFailure == null) {
          firstFailure = "command '" + text + "' failed: " + e;
        }
        if (!continueOnError) {
          throw e;
        }
      }
    }
    return allOk;
  }

  /**
   * Runs the commands and throws if any failed (unless continue-on-error is
   * set), so that a failed setup stops the stress run instead of letting the
   * load start against an unprepared database.
   */
  @Override
  public void runTest() throws Exception {
    super.runTest();
    if (firstFailure != null && !continueOnError) {
      throw new IllegalStateException("setup failed: " + firstFailure);
    }
  }
}
