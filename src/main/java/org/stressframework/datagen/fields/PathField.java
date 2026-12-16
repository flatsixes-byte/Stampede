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
package org.stressframework.datagen.fields;

/**
 * A random path such as {@code /alpha/gamma/beta}: a {@link WordListField}
 * whose words are joined by {@code /} with a leading {@code /}. Useful for
 * URIs, file paths and REST resource paths.
 */
public class PathField extends WordListField {

  public PathField() {
    separator = "/";
    prefix = "/";
  }
}
