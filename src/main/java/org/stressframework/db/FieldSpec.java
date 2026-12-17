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
package org.stressframework.db;

import org.w3c.dom.Element;

import org.stressframework.util.XmlUtils;

/**
 * One field of a generated record:
 * {@code <field name="address.city" type="string" key="false" update="true">${__CITY__}</field>}.
 * The name may be a dotted path; document databases store it nested.
 */
public final class FieldSpec {

  private final String name;
  private final FieldType type;
  private final String template;
  private final boolean key;
  private final boolean updatable;

  public FieldSpec(String name, FieldType type, String template, boolean key, boolean updatable) {
    if (name == null || name.trim().isEmpty()) {
      throw new IllegalArgumentException("field needs a name");
    }
    this.name = name.trim();
    this.type = type == null ? FieldType.STRING : type;
    this.template = template == null ? "" : template;
    this.key = key;
    this.updatable = updatable;
  }

  /** Parses {@code <field>} or {@code <param>}. */
  public static FieldSpec fromElement(Element e) {
    String text = e.getTextContent();
    return new FieldSpec(
        e.getAttribute("name"),
        FieldType.parse(e.getAttribute("type")),
        text == null ? "" : text.trim(),
        XmlUtils.parseBoolean(e.getAttribute("key"), false),
        XmlUtils.parseBoolean(e.getAttribute("update"), false));
  }

  public String getName() {
    return name;
  }

  public FieldType getType() {
    return type;
  }

  public String getTemplate() {
    return template;
  }

  public boolean isKey() {
    return key;
  }

  public boolean isUpdatable() {
    return updatable;
  }

  @Override
  public String toString() {
    return name + ":" + type + (key ? " (key)" : "") + (updatable ? " (update)" : "");
  }
}
