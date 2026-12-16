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

import java.io.PrintStream;
import java.util.Random;

import org.w3c.dom.Node;

/** Holds the configured {@link ParseField}s, keyed by token. */
public interface ParseFieldManager {

  /** A random generator shared by all fields (seedable for repeatable data). */
  Random getRandomNumberGenerator();

  /** Loads every {@code <custom-field>} child of a {@code <custom-fields>} element. */
  void initialize(Node customFieldsNode);

  /**
   * Adds a field built in code rather than from configuration, e.g. a
   * generated ID used repeatedly throughout one template.
   */
  void addCustomField(String token, ParseField field);

  /** The field for a token, or null. */
  ParseField getParseField(String token);

  /** For debugging: lists every configured field. */
  void dumpFieldList(PrintStream ps);
}
