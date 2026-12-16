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
package org.stressframework.validation;

/**
 * Retries a validator until it passes or the attempts run out - for checks
 * against eventually consistent targets such as replicas or caches.
 */
public class RetryingValidator implements Validator {

  public static final int DEFAULT_MAX_ATTEMPTS = 10;

  private final Validator delegate;
  private final int maxAttempts;
  private final long delayMillis;
  private int attempts = 0;
  private Exception lastError;

  public RetryingValidator(Validator delegate) {
    this(delegate, DEFAULT_MAX_ATTEMPTS, 1000L);
  }

  public RetryingValidator(Validator delegate, int maxAttempts, long delayMillis) {
    this.delegate = delegate;
    this.maxAttempts = Math.max(1, maxAttempts);
    this.delayMillis = Math.max(0, delayMillis);
  }

  @Override
  public boolean doValidation() throws InterruptedException {
    while (attempts < maxAttempts) {
      attempts++;
      try {
        if (delegate.doValidation()) {
          return true;
        }
      } catch (InterruptedException e) {
        throw e;
      } catch (Exception e) {
        lastError = e;
      }
      if (attempts < maxAttempts && delayMillis > 0) {
        Thread.sleep(delayMillis);
      }
    }
    if (lastError != null) {
      System.out.println("validation failed after " + attempts + " attempts: " + lastError);
    }
    return false;
  }

  @Override
  public void logResult(boolean passed) {
    delegate.logResult(passed);
  }

  public int getAttempts() {
    return attempts;
  }

  public Exception getLastError() {
    return lastError;
  }
}
