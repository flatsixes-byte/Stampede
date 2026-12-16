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
package org.stressframework.datagen;

import java.util.Map;

import org.w3c.dom.Node;

/**
 * Generates a value for one token in a template. Fields are configured from
 * a {@code <custom-field>} element and loaded by class name, so they need a
 * public no-arg constructor.
 */
public interface ParseField {

  /**
   * @param manager    the owning manager (for the shared random generator)
   * @param configNode the {@code <custom-field>} element, or null when added in code
   */
  void initialize(ParseFieldManager manager, Node configNode);

  /** The token this field replaces. */
  String getToken();

  /** Produces a value for the token. */
  String generateData(String token);

  /**
   * Produces a value using per-document context, letting fields coordinate
   * (e.g. an email address derived from the name generated earlier in the
   * same document). The context is cleared for each new document.
   */
  default String generateData(String token, Map<String, Object> context) {
    return generateData(token);
  }
}
