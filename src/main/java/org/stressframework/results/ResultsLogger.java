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

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;

import org.stressframework.util.TimeUtils;

/**
 * Appends timestamped result lines to a file. Thread safe.
 *
 * <p>Line format: {@code yyyy-MM-dd HH:mm:ss.SSS - PASS - runMs - totalMs - identifier [info]}.
 * The layout is stable so results logs can be grepped and post-processed.
 *
 * <p>Obtain instances through {@link ResultsLoggers#get(String)} so that every
 * tester writing to the same file shares one writer.
 */
public class ResultsLogger {

  private final String filename;
  private BufferedWriter writer;

  public ResultsLogger(String filename) {
    this.filename = filename;
  }

  public String getFilename() {
    return filename;
  }

  /** Opens the file for append, creating parent directories as needed. */
  public synchronized void init() {
    if (writer != null || filename == null) {
      return;
    }
    try {
      File file = new File(filename);
      File parent = file.getAbsoluteFile().getParentFile();
      if (parent != null && !parent.exists()) {
        parent.mkdirs();
      }
      writer = new BufferedWriter(new OutputStreamWriter(
          new FileOutputStream(file, true), StandardCharsets.UTF_8));
    } catch (IOException e) {
      System.err.println("results log not available for write: " + filename + " - " + e.getMessage());
      writer = null;
    }
  }

  public synchronized void close() {
    if (writer != null) {
      try {
        writer.close();
      } catch (IOException e) {
        e.printStackTrace();
      }
      writer = null;
    }
  }

  /** Writes a raw line, prefixed with a timestamp. */
  public synchronized void logResult(String line) {
    if (writer == null) {
      init();
      if (writer == null) {
        return;
      }
    }
    try {
      writer.write(TimeUtils.logTimestamp());
      writer.write(" - ");
      writer.write(line);
      writer.write("\n");
      writer.flush();
    } catch (IOException e) {
      e.printStackTrace();
    }
  }

  public void logResult(ResultsLogEntry entry) {
    logResult(entry.format());
  }

  /** Logs an informational message as a passing zero-time entry. */
  public void logMessage(String msg) {
    ResultsLogEntry entry = new ResultsLogEntry("MESSAGE: " + msg);
    entry.stopTimer();
    entry.setPassFail(true);
    logResult(entry);
  }
}
