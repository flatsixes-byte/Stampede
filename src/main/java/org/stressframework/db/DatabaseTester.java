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

import java.util.List;

import org.w3c.dom.Element;

import org.stressframework.connection.ConnectionData;
import org.stressframework.connection.ServerConfig;
import org.stressframework.core.IterativeStressTester;
import org.stressframework.datagen.TextTemplateParser;

/**
 * Base class of the generic database testers. Handles everything that is
 * not specific to a database:
 *
 * <ul>
 *   <li>choosing the adapter ({@code <adapter>mongodb</adapter>})</li>
 *   <li>building {@link DatabaseConnectionInfo} from {@code connectInfo.xml}
 *       (round-robin across servers and users) plus the test file's
 *       {@code <connection>} overrides</li>
 *   <li>the connection lifecycle via {@link DatabaseConnection}
 *       ({@code connection-mode}: per-thread, shared, per-iteration), and
 *       reconnecting after connection failures ({@code auto-reconnect}, default true)</li>
 *   <li>the {@link Target}, {@link RecordSpec} and {@link RecordGenerator}
 *       ({@code field-config} names the data generator's field file)</li>
 *   <li>classifying failures into {@link ErrorCategory} counts</li>
 * </ul>
 *
 * Subclasses implement {@link #runDatabaseIteration(long)} and use
 * {@link #timed} for each database call so it gets its own statistics.
 */
public abstract class DatabaseTester extends IterativeStressTester {

  protected DatabaseConnection connection;
  protected Target target;
  protected RecordSpec recordSpec;
  protected RecordGenerator generator;
  protected TextTemplateParser templates;
  private boolean autoReconnect = true;

  /** One database operation (or a group of steps) for this iteration. */
  protected abstract boolean runDatabaseIteration(long iteration) throws Exception;

  /** The adapter used when the test file names none; null means one must be named. */
  protected String defaultAdapterName() {
    return null;
  }

  private boolean explicitTargetKey() {
    List<Element> targets = testData.getElements("target");
    return !targets.isEmpty() && !targets.get(0).getAttribute("key").isEmpty();
  }

  /** Whether this tester needs a {@code <target>}; testers that do not can override. */
  protected boolean requiresTarget() {
    return true;
  }

  @Override
  public void connect() throws Exception {
    String adapterName = testData.getElementText("adapter");
    if (adapterName == null) {
      adapterName = testData.getParameter("adapter");
    }
    if (adapterName == null) {
      adapterName = defaultAdapterName();
    }
    if (adapterName == null) {
      throw new IllegalArgumentException(getTestType() + " needs an <adapter> (e.g. mongodb or memory)");
    }
    templates = new TextTemplateParser();
    String fieldConfig = testData.getParameter("field-config");
    if (fieldConfig != null) {
      templates.loadFieldConfig(fieldConfig);
    }
    String seqStart = testData.getParameter("sequence-start");
    if (seqStart != null) {
      Sequences.startAt(Sequences.DEFAULT, Long.parseLong(seqStart.trim()));
    }
    DatabaseAdapter defaults = DatabaseAdapterRegistry.newAdapter(adapterName);
    recordSpec = RecordSpec.fromTestData(testData);
    generator = new RecordGenerator(recordSpec, templates, threadName);
    target = Target.fromTestData(testData, recordSpec);
    if (target != null && defaults.defaultKeyField() != null && recordSpec.getKeyField() == null
        && !explicitTargetKey()) {
      target = new Target(target.getName(), defaults.defaultKeyField(), target.getOptions());
    }
    if (target == null && requiresTarget()) {
      throw new IllegalArgumentException(getTestType() + " needs a <target> (table, collection, ...)");
    }
    autoReconnect = testData.getBooleanParameter("auto-reconnect", true);

    // connection-mode: the test's own, else the connection file's (so it is
    // set in one place with the rest of the connection), else the adapter's
    DatabaseConnectionInfo info = resolveConnectionInfo();
    String modeText = testData.getParameter("connection-mode");
    if (modeText == null) {
      modeText = info.getOption("connection-mode");
    }
    ConnectionMode mode = modeText == null ? defaults.preferredConnectionMode() : ConnectionMode.parse(modeText);
    connection = new DatabaseConnection(adapterName, info, mode, getOperationName());
    connection.setTestFile(getTestFileName());
    if (mode != ConnectionMode.PER_ITERATION) {
      connection.open();
    }
    message(getTestType() + " connected: " + connection);
  }

  /** Connection settings: a server from connectInfo.xml, then the test file's {@code <connection>}. */
  protected DatabaseConnectionInfo resolveConnectionInfo() {
    DatabaseConnectionInfo.Builder b;
    ConnectionData data = getConnectionData();
    if (data != null && data.getServerCount() > 0) {
      String user = data.getUsers().isEmpty() ? null : data.getNextUser();
      ServerConfig server = user == null ? data.getRandomServer() : data.getRandomServerForUser(user);
      if (server == null) {
        server = data.getPrimaryServer();
      }
      b = DatabaseConnectionInfo.builder(server.getInfo());
    } else {
      b = DatabaseConnectionInfo.builder();
    }
    List<Element> overrides = testData.getElements("connection");
    for (Element e : overrides) {
      b.applyOverrides(e);
    }
    return b.build();
  }

  @Override
  public void disconnect() {
    if (connection != null) {
      connection.close();
    }
  }

  /** Closes the connection a stalled call is blocked on (not a shared one). */
  @Override
  public void abortOperation() {
    DatabaseConnection c = connection;
    if (c != null && c.abort()) {
      message("closed the connection to abort a stalled operation");
    }
  }

  /** Reopens the connection after a stall, except a shared one, which was left open. */
  @Override
  protected void recoverAfterStall() throws Exception {
    if (connection != null && connection.getMode() != ConnectionMode.SHARED) {
      connection.reconnect();
    }
  }

  /** The adapter for the current iteration. */
  protected DatabaseAdapter adapter() {
    return connection.getAdapter();
  }

  @Override
  protected final boolean runIteration(long iteration) throws Exception {
    connection.beforeIteration();
    try {
      return runDatabaseIteration(iteration);
    } catch (InterruptedException e) {
      throw e;
    } catch (Exception e) {
      ErrorCategory category = categorize(e);
      DatabaseStats.recordError(category);
      if (category == ErrorCategory.CONNECTION && autoReconnect
          && connection.getMode() != ConnectionMode.PER_ITERATION
          && !(connection.isOpen() && connection.getAdapter().reconnectsAutomatically())) {
        try {
          connection.reconnect();
          message("reconnected after connection failure: " + e);
        } catch (Exception again) {
          message("reconnect failed: " + again);
        }
      }
      throw e;
    } finally {
      connection.afterIteration();
    }
  }

  /** The category of a failure, using the adapter's classification when connected. */
  protected ErrorCategory categorize(Throwable t) {
    if (connection != null && connection.isOpen()) {
      try {
        return connection.getAdapter().classify(t);
      } catch (RuntimeException e) {
        // fall through to the generic classification
      }
    }
    return ErrorCategory.classifyGeneric(t);
  }

  @Override
  protected String describeFailure(Exception e) {
    return "[" + categorize(e) + "] " + e;
  }

  /** Records a verification failure (data read back did not match). */
  protected void verificationFailed(String detail) {
    DatabaseStats.recordError(ErrorCategory.VERIFICATION);
    message("verification failed: " + detail);
    logMessage("thread " + threadName + " verification failed: " + detail);
  }

  /** Requires a non-empty {@code <record>} with a key field. */
  protected void requireKeyedRecord() {
    if (recordSpec.isEmpty()) {
      throw new IllegalArgumentException(getTestType() + " needs a <record> with <field> elements");
    }
    if (recordSpec.getKeyField() == null) {
      throw new IllegalArgumentException(getTestType() + " needs one <field key=\"true\"> in <record>");
    }
  }
}
