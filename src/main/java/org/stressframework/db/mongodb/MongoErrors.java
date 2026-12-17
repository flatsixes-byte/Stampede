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
package org.stressframework.db.mongodb;

import com.mongodb.MongoBulkWriteException;
import com.mongodb.MongoException;
import com.mongodb.MongoExecutionTimeoutException;
import com.mongodb.MongoNodeIsRecoveringException;
import com.mongodb.MongoNotPrimaryException;
import com.mongodb.MongoOperationTimeoutException;
import com.mongodb.MongoSecurityException;
import com.mongodb.MongoSocketException;
import com.mongodb.MongoSocketReadTimeoutException;
import com.mongodb.MongoSocketWriteTimeoutException;
import com.mongodb.MongoTimeoutException;
import com.mongodb.MongoWriteException;
import com.mongodb.bulk.BulkWriteError;

import org.stressframework.db.ErrorCategory;

/**
 * Maps MongoDB driver exceptions to Stampede {@link ErrorCategory}s, using
 * exception types and server error codes.
 */
public final class MongoErrors {

  /** Server error codes. */
  static final int UNAUTHORIZED = 13;
  static final int AUTHENTICATION_FAILED = 18;
  static final int EXCEEDED_TIME_LIMIT = 50;
  static final int WRITE_CONFLICT = 112;
  static final int DUPLICATE_KEY = 11000;
  static final int DUPLICATE_KEY_LEGACY = 11001;
  static final int DUPLICATE_KEY_ON_UPDATE = 12582;

  private MongoErrors() {
  }

  public static ErrorCategory classify(Throwable t) {
    for (Throwable c = t; c != null; c = c.getCause()) {
      // Order matters: a read timeout is also a socket exception.
      if (c instanceof MongoSocketReadTimeoutException || c instanceof MongoSocketWriteTimeoutException
          || c instanceof MongoTimeoutException || c instanceof MongoExecutionTimeoutException
          || c instanceof MongoOperationTimeoutException) {
        return ErrorCategory.TIMEOUT;
      }
      if (c instanceof MongoSecurityException) {
        return ErrorCategory.AUTHENTICATION;
      }
      if (c instanceof MongoSocketException || c instanceof MongoNotPrimaryException
          || c instanceof MongoNodeIsRecoveringException) {
        return ErrorCategory.CONNECTION;
      }
      if (c instanceof MongoBulkWriteException) {
        for (BulkWriteError e : ((MongoBulkWriteException) c).getWriteErrors()) {
          ErrorCategory byCode = byCode(e.getCode());
          if (byCode != null) {
            return byCode;
          }
        }
      }
      if (c instanceof MongoWriteException) {
        ErrorCategory byCode = byCode(((MongoWriteException) c).getError().getCode());
        if (byCode != null) {
          return byCode;
        }
      }
      if (c instanceof MongoException) {
        MongoException m = (MongoException) c;
        ErrorCategory byCode = byCode(m.getCode());
        if (byCode != null) {
          return byCode;
        }
        if (m.hasErrorLabel(MongoException.TRANSIENT_TRANSACTION_ERROR_LABEL)) {
          return ErrorCategory.CONFLICT;
        }
      }
    }
    return ErrorCategory.classifyGeneric(t);
  }

  static ErrorCategory byCode(int code) {
    switch (code) {
      case DUPLICATE_KEY:
      case DUPLICATE_KEY_LEGACY:
      case DUPLICATE_KEY_ON_UPDATE:
        return ErrorCategory.DUPLICATE_KEY;
      case WRITE_CONFLICT:
        return ErrorCategory.CONFLICT;
      case UNAUTHORIZED:
      case AUTHENTICATION_FAILED:
        return ErrorCategory.AUTHENTICATION;
      case EXCEEDED_TIME_LIMIT:
        return ErrorCategory.TIMEOUT;
      default:
        return null;
    }
  }
}
