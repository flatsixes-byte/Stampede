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

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** Timestamp formatting shared by loggers, telemetry and testers. */
public final class TimeUtils {

  /** yyyy-MM-dd HH:mm:ss.SSS - the results log timestamp format. */
  public static final DateTimeFormatter LOG_FORMAT =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

  /** yyyy-MM-dd'T'HH:mm:ss.SSS - the telemetry timestamp format. */
  public static final DateTimeFormatter ISO_MILLIS =
      DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS");

  private static final DateTimeFormatter SECONDS =
      DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

  private static final DateTimeFormatter COMPACT =
      DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

  private TimeUtils() {
  }

  /** Current local time as yyyy-MM-dd HH:mm:ss. */
  public static String getTimeString() {
    return LocalDateTime.now().format(SECONDS);
  }

  /** Current local time as yyyyMMddHHmmssSSS - handy for unique identifiers. */
  public static String getDateString() {
    return LocalDateTime.now().format(COMPACT);
  }

  public static String logTimestamp() {
    return LocalDateTime.now().format(LOG_FORMAT);
  }

  public static String isoTimestamp(long epochMillis) {
    return LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneId.systemDefault())
        .format(ISO_MILLIS);
  }

  /** Formats a duration as e.g. {@code 2d 03:04:05}. */
  public static String formatDuration(Duration d) {
    long seconds = Math.max(0, d.getSeconds());
    long days = seconds / 86400;
    seconds %= 86400;
    String hms = String.format("%02d:%02d:%02d", seconds / 3600, (seconds % 3600) / 60, seconds % 60);
    return days > 0 ? days + "d " + hms : hms;
  }
}
