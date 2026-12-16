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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.w3c.dom.Element;

import org.stressframework.datagen.BaseParseField;
import org.stressframework.util.RandomUtils;
import org.stressframework.util.XmlUtils;

/**
 * A random "First Last" name. The name is stored in the document context,
 * so every occurrence of the token within one document gives the same name,
 * and an {@link EmailField} in the same document can derive an address from it.
 *
 * <pre>
 * &lt;name_data&gt;
 *   &lt;firstnames&gt;&lt;firstname&gt;Ada&lt;/firstname&gt;...&lt;/firstnames&gt;
 *   &lt;lastnames&gt;&lt;lastname&gt;Lovelace&lt;/lastname&gt;...&lt;/lastnames&gt;
 * &lt;/name_data&gt;
 * </pre>
 * A small built-in list is used when no name data is configured.
 */
public class NameField extends BaseParseField {

  /** Context key holding the name generated for the current document. */
  public static final String CONTEXT_KEY = "customName";

  private static final List<String> DEFAULT_FIRST = Arrays.asList(
      "James", "Mary", "Robert", "Patricia", "John", "Jennifer", "Michael", "Linda",
      "Wei", "Aisha", "Carlos", "Yuki", "Olga", "Kwame", "Priya", "Liam");
  private static final List<String> DEFAULT_LAST = Arrays.asList(
      "Smith", "Johnson", "Williams", "Brown", "Jones", "Garcia", "Miller", "Davis",
      "Chen", "Okafor", "Rodriguez", "Tanaka", "Ivanova", "Mensah", "Patel", "Murphy");

  private final List<String> firstNames = new ArrayList<>();
  private final List<String> lastNames = new ArrayList<>();
  private boolean perDocument = true;

  @Override
  protected void configure(String tag, Element element) {
    if (tag.equalsIgnoreCase("name_data")) {
      for (Element list : XmlUtils.childElements(element, "firstnames")) {
        for (Element n : XmlUtils.childElements(list, "firstname")) {
          firstNames.add(XmlUtils.getText(n));
        }
      }
      for (Element list : XmlUtils.childElements(element, "lastnames")) {
        for (Element n : XmlUtils.childElements(list, "lastname")) {
          lastNames.add(XmlUtils.getText(n));
        }
      }
    } else if (tag.equals("per_document")) {
      perDocument = XmlUtils.parseBoolean(text(element), true);
    }
  }

  @Override
  public String generateData(String token) {
    Random r = random();
    String first = RandomUtils.pick(r, firstNames.isEmpty() ? DEFAULT_FIRST : firstNames);
    String last = RandomUtils.pick(r, lastNames.isEmpty() ? DEFAULT_LAST : lastNames);
    return first + " " + last;
  }

  @Override
  public String generateData(String token, Map<String, Object> context) {
    if (!perDocument || context == null) {
      return generateData(token);
    }
    Object existing = context.get(CONTEXT_KEY);
    if (existing != null) {
      return existing.toString();
    }
    String name = generateData(token);
    context.put(CONTEXT_KEY, name);
    return name;
  }
}
