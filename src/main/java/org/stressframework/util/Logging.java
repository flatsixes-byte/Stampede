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

import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogManager;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * Logging for the libraries Stampede uses. The MongoDB driver and Quartz
 * log through SLF4J, which the slf4j-jdk14 binding sends to
 * java.util.logging, so a logger's level can be changed while a run is
 * going ({@code logging org.mongodb.driver FINE} on the control port).
 *
 * <p>By default everything at WARNING and above is printed to the console
 * (standard error, so it is also in the run's console.log). A
 * {@code java.util.logging.config.file} system property replaces this
 * set-up with your own.
 */
public final class Logging {

  /** Loggers whose level was changed: held, because java.util.logging forgets unreferenced loggers. */
  private static final Map<String, Logger> CHANGED = new ConcurrentHashMap<>();

  private static volatile boolean configured;

  private Logging() {
  }

  /** Sets up console logging at WARNING, once, unless a logging config file was given. */
  public static synchronized void configure() {
    if (configured || System.getProperty("java.util.logging.config.file") != null
        || System.getProperty("java.util.logging.config.class") != null) {
      configured = true;
      return;
    }
    LogManager.getLogManager().reset();
    Logger root = Logger.getLogger("");
    root.setLevel(Level.WARNING);
    Handler console = new StderrHandler();
    console.setLevel(Level.ALL); // the loggers' own levels decide
    root.addHandler(console);
    configured = true;
  }

  /** Sets {@code name}'s level now; children without their own level follow it. */
  public static void setLevel(String name, Level level) {
    configure();
    Logger logger = Logger.getLogger(name);
    logger.setLevel(level);
    CHANGED.put(name, logger);
  }

  /**
   * The level {@code name} logs at now: its own, or else the nearest
   * parent's (org.mongodb.driver.connection follows org.mongodb.driver).
   */
  public static String effectiveLevel(String name) {
    configure();
    for (Logger l = Logger.getLogger(name == null ? "" : name); l != null; l = l.getParent()) {
      if (l.getLevel() != null) {
        return l.getLevel().getName();
      }
    }
    return Level.INFO.getName(); // java.util.logging's own default
  }

  /** Every level set by name: the changed loggers, and the root as "". */
  public static Map<String, String> explicitLevels() {
    configure();
    Map<String, String> m = new TreeMap<>();
    m.put("", effectiveLevel(""));
    CHANGED.forEach((name, logger) -> {
      if (logger.getLevel() != null) {
        m.put(name, logger.getLevel().getName());
      }
    });
    return m;
  }

  /** The loggers whose level was changed, by name, with their levels. */
  public static Map<String, String> changedLevels() {
    Map<String, String> m = new TreeMap<>();
    CHANGED.forEach((name, logger) -> m.put(name.isEmpty() ? "(root)" : name, String.valueOf(logger.getLevel())));
    return m;
  }

  /**
   * Writes to whatever System.err is when a record arrives (the JDK's
   * ConsoleHandler keeps the stream it started with, so it would miss
   * the run's console.log).
   */
  private static final class StderrHandler extends Handler {
    StderrHandler() {
      setFormatter(new LineFormatter());
    }

    @Override
    public void publish(LogRecord r) {
      if (isLoggable(r)) {
        System.err.print(getFormatter().format(r));
      }
    }

    @Override
    public void flush() {
      System.err.flush();
    }

    @Override
    public void close() {
      flush();
    }
  }

  /** {@code 2026-12-17 15:20:01.123 [FINE] org.mongodb.driver.protocol.command - message}. */
  private static final class LineFormatter extends Formatter {
    @Override
    public String format(LogRecord r) {
      StringBuilder sb = new StringBuilder()
          .append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS").format(new Date(r.getMillis())))
          .append(" [").append(r.getLevel()).append("] ").append(r.getLoggerName()).append(" - ")
          .append(formatMessage(r)).append(System.lineSeparator());
      if (r.getThrown() != null) {
        StringWriter sw = new StringWriter();
        r.getThrown().printStackTrace(new PrintWriter(sw));
        sb.append(sw);
      }
      return sb.toString();
    }
  }
}
