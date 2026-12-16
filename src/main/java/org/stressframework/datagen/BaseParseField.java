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

import java.util.Random;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import org.stressframework.util.XmlUtils;

/**
 * Convenience base for fields. Reads the common elements
 * ({@code <token>}, {@code <min>}, {@code <max>}, {@code <use_current>})
 * and hands every other child element of the {@code <custom-field>} to
 * {@link #configure(String, Element)}, so a subclass only handles its own
 * options.
 *
 * <pre>
 * &lt;custom-field&gt;
 *   &lt;class&gt;YesNoField&lt;/class&gt;
 *   &lt;token&gt;__YES_NO__&lt;/token&gt;
 *   &lt;use_mixed_case&gt;true&lt;/use_mixed_case&gt;
 * &lt;/custom-field&gt;
 * </pre>
 */
public abstract class BaseParseField implements ParseField {

  protected ParseFieldManager parseFieldManager;
  protected String token;
  protected int minValue = 0;
  protected int maxValue = 0;
  protected boolean useCurrent = false;

  /** Needed for class loading. */
  public BaseParseField() {
  }

  @Override
  public void initialize(ParseFieldManager manager, Node configNode) {
    this.parseFieldManager = manager;
    if (configNode == null || configNode.getNodeType() != Node.ELEMENT_NODE) {
      afterConfigure();
      return;
    }
    for (Element child : XmlUtils.childElements(configNode)) {
      String tag = child.getTagName();
      String text = XmlUtils.getText(child);
      switch (tag) {
        case "class":
          break;
        case "token":
          if (!XmlUtils.isBlank(text)) {
            token = text;
          }
          break;
        case "min":
          minValue = XmlUtils.parseInt(text, minValue);
          break;
        case "max":
          maxValue = XmlUtils.parseInt(text, maxValue);
          break;
        case "use_current":
          useCurrent = XmlUtils.parseBoolean(text, useCurrent);
          break;
        default:
          configure(tag, child);
          break;
      }
    }
    afterConfigure();
  }

  /** Handles a field-specific configuration element. Unknown elements are ignored by default. */
  protected void configure(String tag, Element element) {
  }

  /** Called after configuration is read (also when the field is added in code). */
  protected void afterConfigure() {
  }

  @Override
  public String getToken() {
    return token;
  }

  public void setToken(String token) {
    this.token = token;
  }

  /** The manager's shared generator, or a fresh one when used stand-alone. */
  protected Random random() {
    return parseFieldManager != null ? parseFieldManager.getRandomNumberGenerator() : new Random();
  }

  protected static String text(Element e) {
    return XmlUtils.getText(e);
  }

  @Override
  public String toString() {
    return getClass().getSimpleName() + "(" + token + ")";
  }
}
