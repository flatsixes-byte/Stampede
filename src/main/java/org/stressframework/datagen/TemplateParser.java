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

import java.io.InputStream;
import java.io.OutputStream;
import java.util.Map;

/** Generates a document from a template by substituting generated values for tokens. */
public interface TemplateParser {

  void parseTemplate(InputStream template, OutputStream output) throws TemplateParserException;

  /**
   * Generates a value for a single token, so the parser can be driven
   * externally (e.g. to produce matching data when updating a document
   * generated earlier from the same template).
   */
  String parseField(String token);

  /** Replaces the per-document context shared between fields. */
  void setContextData(Map<String, Object> context);
}
