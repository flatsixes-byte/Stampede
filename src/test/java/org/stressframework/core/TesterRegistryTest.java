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

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import org.stressframework.examples.HttpTester;
import org.stressframework.examples.SleepTester;

class TesterRegistryTest {

  public static class LocalTester extends StressTester {
    @Override
    public String getTestType() {
      return "LocalTester";
    }

    @Override
    public void runTest() {
    }
  }

  @Test
  void findsServiceProvidersCaseInsensitively() throws Exception {
    TesterRegistry.initialize();
    assertTrue(TesterRegistry.newTester("sleeptester") instanceof SleepTester);
    assertTrue(TesterRegistry.newTester("HttpTester") instanceof HttpTester);
  }

  @Test
  void acceptsFullyQualifiedClassNames() throws Exception {
    assertTrue(TesterRegistry.newTester(LocalTester.class.getName()) instanceof LocalTester);
    assertTrue(TesterRegistry.isRegistered("LocalTester"));
  }

  @Test
  void unknownTypeIsAClearError() {
    IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
        () -> TesterRegistry.newTester("NoSuchTester"));
    assertTrue(e.getMessage().contains("known types"));
  }
}
