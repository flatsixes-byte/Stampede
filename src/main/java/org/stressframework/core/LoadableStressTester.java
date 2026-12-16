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
package org.stressframework.core;

/**
 * The contract that lets the framework create a tester by reflection from
 * nothing more than the {@code <testtype>} in a config file.
 *
 * <p>{@link StressTester} implements this; it is kept as a separate
 * interface so that the scheduling code can depend on the contract alone.
 */
public interface LoadableStressTester {

  /** The token used as {@code <testtype>} in config files to select this tester. */
  String getTestType();

  /** Creates the TestData subclass this tester expects, from a config file. */
  TestData getTestDataInstance(String fileName) throws Exception;

  /**
   * Called after no-arg construction instead of passing data to a
   * constructor. Connection details come from the ConnectionDataManager.
   */
  void initialize(TestData data, String threadName) throws Exception;
}
