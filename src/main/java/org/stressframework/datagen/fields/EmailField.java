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
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.w3c.dom.Element;

import org.stressframework.datagen.BaseParseField;
import org.stressframework.util.RandomUtils;
import org.stressframework.util.XmlUtils;

/**
 * A random email address. When a {@link NameField} has generated a name in
 * the same document the address is derived from it
 * ({@code first.last<NN>@domain}); otherwise the local part is random.
 * Domains default to the reserved {@code example.com/org/net}, so generated
 * data never targets real mailboxes.
 *
 * <pre>&lt;domains&gt;&lt;domain&gt;test.example&lt;/domain&gt;&lt;/domains&gt;</pre>
 */
public class EmailField extends BaseParseField {

  private final List<String> domains = new ArrayList<>();

  @Override
  protected void configure(String tag, Element element) {
    if (tag.equals("domains")) {
      for (Element d : XmlUtils.childElements(element, "domain")) {
        domains.add(XmlUtils.getText(d));
      }
    }
  }

  @Override
  protected void afterConfigure() {
    if (domains.isEmpty()) {
      domains.add("example.com");
      domains.add("example.org");
      domains.add("example.net");
    }
  }

  @Override
  public String generateData(String token) {
    return generateData(token, null);
  }

  @Override
  public String generateData(String token, Map<String, Object> context) {
    Random r = random();
    Object name = context == null ? null : context.get(NameField.CONTEXT_KEY);
    String local;
    if (name != null) {
      local = name.toString().trim().toLowerCase().replaceAll("[^a-z0-9]+", ".") + r.nextInt(100);
    } else {
      StringBuilder sb = new StringBuilder();
      int len = 6 + r.nextInt(6);
      for (int i = 0; i < len; i++) {
        sb.append((char) ('a' + r.nextInt(26)));
      }
      local = sb.toString();
    }
    return local + "@" + RandomUtils.pick(r, domains);
  }
}
