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

import org.w3c.dom.Element;

import org.stressframework.datagen.BaseParseField;
import org.stressframework.util.RandomUtils;
import org.stressframework.util.XmlUtils;

/**
 * A uniform random integer between {@code <min>} and {@code <max>}
 * inclusive, optionally formatted with a {@link String#format} pattern
 * ({@code <format>%06d</format>}).
 */
public class IntegerField extends BaseParseField {

  private String format = "%d";

  @Override
  protected void configure(String tag, Element element) {
    if (tag.equals("format") && !XmlUtils.isBlank(text(element))) {
      format = text(element);
    }
  }

  @Override
  protected void afterConfigure() {
    if (maxValue < minValue) {
      maxValue = minValue;
    }
  }

  @Override
  public String generateData(String token) {
    return String.format(format, RandomUtils.between(random(), minValue, maxValue));
  }
}
