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
import java.util.Random;

import org.w3c.dom.Element;

import org.stressframework.datagen.BaseParseField;
import org.stressframework.util.RandomUtils;
import org.stressframework.util.XmlUtils;

/**
 * Between {@code <min>} and {@code <max>} words (inclusive, default 1)
 * chosen at random from a word list, joined by {@code <separator>}
 * (default a space). Use min = max = 1 to pick one value from a list.
 *
 * <pre>
 * &lt;custom-field&gt;
 *   &lt;class&gt;WordListField&lt;/class&gt;&lt;token&gt;__TAGS__&lt;/token&gt;
 *   &lt;min&gt;1&lt;/min&gt;&lt;max&gt;4&lt;/max&gt;
 *   &lt;words&gt;&lt;word&gt;red&lt;/word&gt;&lt;word&gt;green&lt;/word&gt;&lt;word&gt;blue&lt;/word&gt;&lt;/words&gt;
 * &lt;/custom-field&gt;
 * </pre>
 */
public class WordListField extends BaseParseField {

  protected final List<String> words = new ArrayList<>();
  protected String separator = " ";
  protected String prefix = "";

  @Override
  protected void configure(String tag, Element element) {
    if (tag.equals("words")) {
      for (Element w : XmlUtils.childElements(element, "word")) {
        String word = XmlUtils.getText(w);
        if (!XmlUtils.isBlank(word)) {
          words.add(word);
        }
      }
    } else if (tag.equals("separator")) {
      // whitespace-only separators are significant here
      separator = element.getTextContent();
    }
  }

  @Override
  protected void afterConfigure() {
    if (minValue <= 0) {
      minValue = 1;
    }
    if (maxValue < minValue) {
      maxValue = minValue;
    }
  }

  public void addWord(String word) {
    words.add(word);
  }

  @Override
  public String generateData(String token) {
    if (words.isEmpty()) {
      return "";
    }
    Random r = random();
    int count = RandomUtils.between(r, minValue, maxValue);
    StringBuilder sb = new StringBuilder(prefix);
    for (int i = 0; i < count; i++) {
      if (i > 0) {
        sb.append(separator);
      }
      sb.append(RandomUtils.pick(r, words));
    }
    return sb.toString();
  }
}
