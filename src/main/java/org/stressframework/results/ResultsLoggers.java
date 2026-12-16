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

import java.io.File;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.stressframework.util.PathExpander;
import org.stressframework.util.XmlUtils;

/**
 * Registry of results loggers, one per file.
 *
 * <p>A log file name of {@code auto} resolves to the default results log
 * (set from the stress config's {@code results-logfile}, or
 * {@code stress-results.log} in the working directory). A blank name means
 * "no results logging" and returns null.
 */
public final class ResultsLoggers {

  public static final String AUTO = "auto";
  public static final String DEFAULT_LOG_FILE = "stress-results.log";

  private static final Map<String, ResultsLogger> LOGGERS = new ConcurrentHashMap<>();
  private static volatile String defaultLogFile = DEFAULT_LOG_FILE;

  private ResultsLoggers() {
  }

  public static void setDefaultLogFile(String fileName) {
    if (!XmlUtils.isBlank(fileName)) {
      defaultLogFile = PathExpander.expand(fileName);
    }
  }

  public static String getDefaultLogFile() {
    return defaultLogFile;
  }

  /** The default results logger. */
  public static ResultsLogger getDefault() {
    return get(AUTO);
  }

  /** Returns the shared logger for a file, creating it on first use. */
  public static ResultsLogger get(String fileName) {
    if (XmlUtils.isBlank(fileName)) {
      return null;
    }
    String resolved = AUTO.equalsIgnoreCase(fileName.trim()) ? defaultLogFile : PathExpander.expand(fileName.trim());
    String key = new File(resolved).getAbsolutePath();
    return LOGGERS.computeIfAbsent(key, k -> {
      ResultsLogger logger = new ResultsLogger(k);
      logger.init();
      return logger;
    });
  }

  /** Writes a message to every open results log. */
  public static void logMessageToAll(String msg) {
    for (ResultsLogger logger : LOGGERS.values()) {
      logger.logMessage(msg);
    }
  }

  public static void closeAll() {
    for (ResultsLogger logger : LOGGERS.values()) {
      logger.close();
    }
    LOGGERS.clear();
  }
}
