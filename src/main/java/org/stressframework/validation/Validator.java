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
 * A unit of deferred verification, run by the {@link ValidationManager} off
 * the load-generating thread - for example re-reading data that a tester
 * wrote, checking that a replica caught up, or comparing a response against
 * an expected result.
 *
 * <p>All the data a validator needs must be captured in the instance when it
 * is queued.
 */
public interface Validator {

  /** Performs the check. @return true when validation passed */
  boolean doValidation() throws Exception;

  /** Records the outcome (results log, notifier, telemetry...). */
  void logResult(boolean passed);
}
