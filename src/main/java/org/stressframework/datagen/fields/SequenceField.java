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

import java.util.concurrent.atomic.AtomicLong;

import org.w3c.dom.Element;

import org.stressframework.datagen.BaseParseField;
import org.stressframework.util.XmlUtils;

/**
 * A thread-safe increasing sequence, for unique IDs or keys. Starts at
 * {@code <min>} (default 1) and steps by {@code <step>} (default 1);
 * {@code <format>} is a {@link String#format} pattern, e.g.
 * {@code ORD-%08d}.
 */
public class SequenceField extends BaseParseField {

  private final AtomicLong next = new AtomicLong(1);
  private long step = 1;
  private String format = "%d";

  @Override
  protected void configure(String tag, Element element) {
    if (tag.equals("format") && !XmlUtils.isBlank(text(element))) {
      format = text(element);
    } else if (tag.equals("step")) {
      step = XmlUtils.parseLong(text(element), 1);
    } else if (tag.equals("start")) {
      minValue = XmlUtils.parseInt(text(element), 1);
    }
  }

  @Override
  protected void afterConfigure() {
    next.set(minValue != 0 ? minValue : 1);
  }

  @Override
  public String generateData(String token) {
    return String.format(format, next.getAndAdd(step));
  }
}
