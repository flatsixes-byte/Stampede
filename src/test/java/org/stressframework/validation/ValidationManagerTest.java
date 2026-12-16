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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

class ValidationManagerTest {

  @Test
  void retryingValidatorPassesOnceTargetCatchesUp() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    Validator eventuallyConsistent = new Validator() {
      public boolean doValidation() {
        return calls.incrementAndGet() >= 3;
      }

      public void logResult(boolean passed) {
      }
    };
    ValidationManager mgr = new ValidationManager(2);
    CompletionNotifier n = mgr.validateThis(new RetryingValidator(eventuallyConsistent, 5, 10), null);
    assertTrue(n.awaitCompletion(5000));
    assertTrue(n.getResult());
    assertEquals(3, calls.get());

    CompletionNotifier failing = mgr.validateThis(new RetryingValidator(new Validator() {
      public boolean doValidation() {
        throw new IllegalStateException("boom");
      }

      public void logResult(boolean passed) {
      }
    }, 2, 1), null);
    assertTrue(failing.awaitCompletion(5000));
    assertFalse(failing.getResult());

    assertTrue(mgr.shutdown(5000));
    assertEquals(1, mgr.getPassedCount());
    assertEquals(1, mgr.getFailedCount());
    assertEquals(0, mgr.getPendingCount());
  }
}
