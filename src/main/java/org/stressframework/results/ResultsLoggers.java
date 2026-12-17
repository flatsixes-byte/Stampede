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

  /**
   * Moves an existing log file aside, renamed with its last-modified time
   * ({@code mongo-results-2026-12-17_12-23-05.log}), so a new run starts a
   * fresh file instead of appending to an old run's.
   *
   * @return the file it was saved as, or null if there was none
   */
  public static File saveExisting(String fileName) {
    if (XmlUtils.isBlank(fileName)) {
      return null;
    }
    File file = new File(PathExpander.expand(fileName.trim())).getAbsoluteFile();
    if (!file.isFile() || file.length() == 0) {
      return null;
    }
    ResultsLogger open = LOGGERS.remove(file.getAbsolutePath());
    if (open != null) {
      open.close();
    }
    String stamp = java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(file.lastModified()),
        java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"));
    String name = file.getName();
    int dot = name.lastIndexOf('.');
    String saved = (dot > 0 ? name.substring(0, dot) : name) + "-" + stamp + (dot > 0 ? name.substring(dot) : "");
    File target = new File(file.getParentFile(), saved);
    for (int i = 2; target.exists(); i++) {
      target = new File(file.getParentFile(), saved.replace(stamp, stamp + "-" + i));
    }
    if (!file.renameTo(target)) {
      System.err.println("could not save the previous results log " + file + "; appending to it");
      return null;
    }
    System.out.println("previous results log saved as " + target);
    return target;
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
