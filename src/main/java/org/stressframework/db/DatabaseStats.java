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

import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.stressframework.core.StressContext;

/**
 * Run-wide database counters shared by all testers: failures by
 * {@link ErrorCategory} and records written. Published as telemetry
 * ({@code db.errors.<category>}, {@code db.records.written}).
 */
public final class DatabaseStats {

  private static final Map<ErrorCategory, AtomicLong> ERRORS = new EnumMap<>(ErrorCategory.class);
  private static final AtomicLong RECORDS_WRITTEN = new AtomicLong();

  static {
    for (ErrorCategory c : ErrorCategory.values()) {
      ERRORS.put(c, new AtomicLong());
    }
  }

  private DatabaseStats() {
  }

  public static void recordError(ErrorCategory category) {
    ErrorCategory c = category == null ? ErrorCategory.OTHER : category;
    long n = ERRORS.get(c).incrementAndGet();
    StressContext.sendTelemetry("db.errors." + c.name().toLowerCase(), Long.toString(n));
  }

  public static long getErrorCount(ErrorCategory category) {
    return ERRORS.get(category).get();
  }

  public static void addRecordsWritten(long n) {
    long total = RECORDS_WRITTEN.addAndGet(n);
    StressContext.sendTelemetry("db.records.written", Long.toString(total));
  }

  public static long getRecordsWritten() {
    return RECORDS_WRITTEN.get();
  }

  /** e.g. {@code errors: TIMEOUT=3 CONFLICT=1}, or {@code errors: none}. */
  public static String summary() {
    StringBuilder sb = new StringBuilder("errors:");
    for (Map.Entry<ErrorCategory, AtomicLong> e : ERRORS.entrySet()) {
      if (e.getValue().get() > 0) {
        sb.append(' ').append(e.getKey()).append('=').append(e.getValue().get());
      }
    }
    return sb.length() == "errors:".length() ? "errors: none" : sb.toString();
  }

  /** Clears all counters (for tests). */
  public static void reset() {
    for (AtomicLong a : ERRORS.values()) {
      a.set(0);
    }
    RECORDS_WRITTEN.set(0);
  }
}
