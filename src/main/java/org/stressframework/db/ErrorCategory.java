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

import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.concurrent.TimeoutException;

/**
 * Database-neutral classification of failures, so a run can report
 * "37 timeouts, 12 conflicts" rather than just "49 failures". Adapters map
 * their driver's exceptions onto these via
 * {@link DatabaseAdapter#classify(Throwable)}.
 */
public enum ErrorCategory {
  /** The operation or connection attempt timed out. */
  TIMEOUT,
  /** The connection failed, was refused or was lost. */
  CONNECTION,
  /** An insert collided with an existing key. */
  DUPLICATE_KEY,
  /** A write conflict, deadlock or optimistic-locking failure. */
  CONFLICT,
  /** Authentication or authorisation failed. */
  AUTHENTICATION,
  /** The operation succeeded but returned data that did not match what was expected. */
  VERIFICATION,
  /** Anything else. */
  OTHER;

  /**
   * Generic classification from standard Java exceptions and common message
   * wording; adapters should refine this for their own driver exceptions.
   */
  public static ErrorCategory classifyGeneric(Throwable t) {
    for (Throwable c = t; c != null; c = c.getCause()) {
      if (c instanceof DatabaseException) {
        return ((DatabaseException) c).getCategory();
      }
      if (c instanceof SocketTimeoutException || c instanceof TimeoutException) {
        return TIMEOUT;
      }
      if (c instanceof ConnectException || c instanceof UnknownHostException || c instanceof SocketException) {
        return CONNECTION;
      }
    }
    for (Throwable c = t; c != null; c = c.getCause()) {
      String m = c.getMessage() == null ? "" : c.getMessage().toLowerCase(Locale.ROOT);
      if (m.contains("duplicate")) {
        return DUPLICATE_KEY;
      }
      if (m.contains("timed out") || m.contains("timeout")) {
        return TIMEOUT;
      }
      if (m.contains("deadlock") || m.contains("conflict")) {
        return CONFLICT;
      }
      if (m.contains("authenticat") || m.contains("unauthori") || m.contains("permission denied")) {
        return AUTHENTICATION;
      }
      if (m.contains("connection")) {
        return CONNECTION;
      }
    }
    return OTHER;
  }
}
