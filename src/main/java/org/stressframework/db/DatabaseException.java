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

/** A database operation failed; carries the {@link ErrorCategory}. */
public class DatabaseException extends Exception {

  private static final long serialVersionUID = 1L;

  private final ErrorCategory category;

  public DatabaseException(ErrorCategory category, String message) {
    super(message);
    this.category = category == null ? ErrorCategory.OTHER : category;
  }

  public DatabaseException(ErrorCategory category, String message, Throwable cause) {
    super(message, cause);
    this.category = category == null ? ErrorCategory.OTHER : category;
  }

  public ErrorCategory getCategory() {
    return category;
  }
}
