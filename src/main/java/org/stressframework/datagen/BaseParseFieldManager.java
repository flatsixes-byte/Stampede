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

import java.io.IOException;
import java.io.PrintStream;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import org.stressframework.util.PathExpander;
import org.stressframework.util.XmlUtils;

/**
 * Loads {@link ParseField}s from configuration:
 *
 * <pre>
 * &lt;custom-fields seed="42"&gt;            &lt;!-- seed is optional: repeatable data --&gt;
 *   &lt;custom-field&gt;
 *     &lt;class&gt;NameField&lt;/class&gt;          &lt;!-- short name = built-in field --&gt;
 *     &lt;token&gt;__NAME__&lt;/token&gt;
 *   &lt;/custom-field&gt;
 *   &lt;custom-field&gt;
 *     &lt;class&gt;com.acme.OrderIdField&lt;/class&gt;  &lt;!-- or any class on the classpath --&gt;
 *     &lt;token&gt;__ORDER_ID__&lt;/token&gt;
 *   &lt;/custom-field&gt;
 * &lt;/custom-fields&gt;
 * </pre>
 *
 * Class names without a package resolve to {@code org.stressframework.datagen.fields}.
 */
public class BaseParseFieldManager implements ParseFieldManager {

  public static final String BUILT_IN_PACKAGE = "org.stressframework.datagen.fields.";

  /** Loaded classes are cached to avoid repeated class loading in long runs. */
  private static final Map<String, Class<? extends ParseField>> CLASS_CACHE = new ConcurrentHashMap<>();

  private final Random random;
  private final Map<String, ParseField> fields = new ConcurrentHashMap<>();

  public BaseParseFieldManager() {
    this.random = new Random();
  }

  public BaseParseFieldManager(long seed) {
    this.random = new Random(seed);
  }

  @Override
  public Random getRandomNumberGenerator() {
    return random;
  }

  public void setSeed(long seed) {
    random.setSeed(seed);
  }

  /**
   * Loads a config file. The {@code <custom-fields>} element may be the
   * root or a direct child of the root.
   */
  public void loadConfig(String fileName) throws IOException {
    Document doc = XmlUtils.parse(PathExpander.expand(fileName));
    Element root = doc.getDocumentElement();
    if (root.getTagName().equalsIgnoreCase("custom-fields")) {
      initialize(root);
    } else {
      for (Element e : XmlUtils.childElements(root, "custom-fields")) {
        initialize(e);
      }
    }
  }

  @Override
  public void initialize(Node customFieldsNode) {
    if (customFieldsNode == null || customFieldsNode.getNodeType() != Node.ELEMENT_NODE) {
      return;
    }
    String seed = ((Element) customFieldsNode).getAttribute("seed");
    if (!XmlUtils.isBlank(seed)) {
      setSeed(Long.parseLong(seed.trim()));
    }
    for (Element e : XmlUtils.childElements(customFieldsNode, "custom-field")) {
      loadCustomField(e);
    }
  }

  /** Instantiates and configures the field described by a {@code <custom-field>} element. */
  public ParseField loadCustomField(Element config) {
    String className = XmlUtils.childText(config, "class");
    if (XmlUtils.isBlank(className)) {
      throw new IllegalArgumentException("<custom-field> without <class>");
    }
    try {
      ParseField field = loadClass(className).getDeclaredConstructor().newInstance();
      field.initialize(this, config);
      if (field.getToken() == null) {
        throw new IllegalArgumentException("custom field " + className + " has no <token>");
      }
      fields.put(field.getToken(), field);
      return field;
    } catch (ReflectiveOperationException e) {
      throw new IllegalArgumentException("cannot load custom field class " + className, e);
    }
  }

  private static Class<? extends ParseField> loadClass(String className) throws ClassNotFoundException {
    Class<? extends ParseField> c = CLASS_CACHE.get(className);
    if (c != null) {
      return c;
    }
    Class<?> raw;
    try {
      raw = Class.forName(className.contains(".") ? className : BUILT_IN_PACKAGE + className);
    } catch (ClassNotFoundException e) {
      raw = Class.forName(className);
    }
    c = raw.asSubclass(ParseField.class);
    CLASS_CACHE.put(className, c);
    return c;
  }

  @Override
  public void addCustomField(String token, ParseField field) {
    if (token == null || field == null) {
      return;
    }
    field.initialize(this, null);
    if (field instanceof BaseParseField && field.getToken() == null) {
      ((BaseParseField) field).setToken(token);
    }
    fields.put(token, field);
  }

  @Override
  public ParseField getParseField(String token) {
    return token == null ? null : fields.get(token);
  }

  @Override
  public void dumpFieldList(PrintStream ps) {
    ps.println("ParseFieldManager fields:");
    for (Map.Entry<String, ParseField> e : fields.entrySet()) {
      ps.println(e.getKey() + " -> " + e.getValue().getClass().getName());
    }
  }
}
