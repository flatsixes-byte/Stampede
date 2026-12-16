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
package org.stressframework.connection;

import java.io.File;
import java.io.IOException;

import org.stressframework.util.PathExpander;

/**
 * Process-wide holder for the {@link ConnectionData} loaded from the
 * connection file. Testers fetch it with {@link #getConnectionData()} rather
 * than having it passed in at construction, which lets them be created by
 * reflection.
 */
public final class ConnectionDataManager {

  private static volatile ConnectionData connectionData;

  private ConnectionDataManager() {
  }

  /** Loads (or reloads) the connection file. */
  public static synchronized ConnectionData initialize(String fileName) throws IOException {
    if (fileName == null) {
      throw new IOException("connection file name is null");
    }
    String expanded = PathExpander.expand(fileName);
    if (!new File(expanded).exists()) {
      throw new IOException("connection file does not exist: " + expanded);
    }
    System.out.println("initializing connection data:  " + expanded);
    connectionData = new ConnectionData(expanded);
    return connectionData;
  }

  /** Installs connection data built in code (for embedding or tests). */
  public static void setConnectionData(ConnectionData data) {
    connectionData = data;
  }

  /** The current connection data, or null when none has been loaded. */
  public static ConnectionData getConnectionData() {
    return connectionData;
  }

  /** Loads a connection file and prints what was understood. */
  public static void main(String[] args) throws IOException {
    if (args.length == 0) {
      System.out.println("usage: ConnectionDataManager connectInfo.xml");
      System.exit(1);
    }
    System.out.println(initialize(args[0]));
  }
}
