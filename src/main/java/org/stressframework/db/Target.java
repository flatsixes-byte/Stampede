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

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.w3c.dom.Element;

import org.stressframework.core.TestData;
import org.stressframework.util.PathExpander;
import org.stressframework.util.XmlUtils;

/**
 * What a test operates on - a table, collection, bucket, keyspace... - and
 * which field is the key. Kept separate from connection settings so the
 * same connection can drive different targets.
 *
 * <pre>
 * &lt;target name="orders" key="_id"&gt;
 *   &lt;option name="write-concern"&gt;majority&lt;/option&gt;   &lt;!-- adapter-specific --&gt;
 * &lt;/target&gt;
 * </pre>
 * {@code <target>orders</target>} also works. The key defaults to the
 * record's key field, then {@code id}.
 */
public final class Target {

  public static final String DEFAULT_KEY = "id";

  private final String name;
  private final String keyField;
  private final Map<String, String> options;

  public Target(String name, String keyField, Map<String, String> options) {
    if (name == null || name.trim().isEmpty()) {
      throw new IllegalArgumentException("target needs a name");
    }
    this.name = name.trim();
    this.keyField = keyField == null || keyField.trim().isEmpty() ? DEFAULT_KEY : keyField.trim();
    this.options = Collections.unmodifiableMap(new LinkedHashMap<>(options == null ? Collections.emptyMap() : options));
  }

  public Target(String name, String keyField) {
    this(name, keyField, null);
  }

  /** The {@code <target>} of a test file; null if absent. */
  public static Target fromTestData(TestData data, RecordSpec spec) {
    List<Element> targets = data.getElements("target");
    if (targets.isEmpty()) {
      String name = data.getParameter("target");
      return name == null ? null : new Target(name, spec == null ? null : spec.getKeyFieldName());
    }
    Element e = targets.get(0);
    String name = e.getAttribute("name");
    if (name.isEmpty()) {
      name = XmlUtils.getText(e);
    }
    String key = e.getAttribute("key");
    if (key.isEmpty() && spec != null) {
      key = spec.getKeyFieldName();
    }
    Map<String, String> options = new LinkedHashMap<>();
    for (Element o : XmlUtils.childElements(e, "option")) {
      options.put(o.getAttribute("name"), PathExpander.expand(XmlUtils.getText(o)));
    }
    return new Target(PathExpander.expand(name), key, options);
  }

  public String getName() {
    return name;
  }

  public String getKeyField() {
    return keyField;
  }

  public Map<String, String> getOptions() {
    return options;
  }

  public String getOption(String name, String defaultValue) {
    String v = options.get(name);
    return v == null ? defaultValue : v;
  }

  @Override
  public String toString() {
    return name + " (key " + keyField + ")";
  }
}
