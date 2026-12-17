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

import java.util.Locale;

/** How testers hold their database connections ({@code connection-mode} parameter). */
public enum ConnectionMode {
  /** Each tester thread opens its own connection and keeps it (default; models separate clients). */
  PER_THREAD,
  /** Threads with the same settings share one connection; the adapter must be thread-safe (models an app server's pooled client). */
  SHARED,
  /** A new connection for every iteration (connection storm testing). */
  PER_ITERATION;

  public static ConnectionMode parse(String text) {
    if (text == null || text.trim().isEmpty()) {
      return PER_THREAD;
    }
    switch (text.trim().toLowerCase(Locale.ROOT).replace('_', '-')) {
      case "per-thread": case "thread": return PER_THREAD;
      case "shared": return SHARED;
      case "per-iteration": case "iteration": return PER_ITERATION;
      default: throw new IllegalArgumentException("unknown connection-mode: " + text
          + " (expected per-thread, shared or per-iteration)");
    }
  }
}
