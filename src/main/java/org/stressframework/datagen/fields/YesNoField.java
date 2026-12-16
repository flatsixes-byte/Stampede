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
import org.stressframework.util.XmlUtils;

/**
 * Random yes/no value. Default output is {@code YES}/{@code NO}.
 * Options: {@code <use_mixed_case>} gives {@code Yes}/{@code No},
 * {@code <use_abbreviation>} gives {@code Y}/{@code N},
 * {@code <use_boolean>} gives {@code true}/{@code false}.
 */
public class YesNoField extends BaseParseField {

  private boolean useMixedCase = false;
  private boolean useAbbreviation = false;
  private boolean useBoolean = false;

  @Override
  protected void configure(String tag, Element element) {
    switch (tag) {
      case "use_mixed_case": useMixedCase = XmlUtils.parseBoolean(text(element), false); break;
      case "use_abbreviation": useAbbreviation = XmlUtils.parseBoolean(text(element), false); break;
      case "use_boolean": useBoolean = XmlUtils.parseBoolean(text(element), false); break;
      default: break;
    }
  }

  @Override
  public String generateData(String token) {
    boolean yes = random().nextBoolean();
    if (useBoolean) {
      return Boolean.toString(yes);
    }
    if (useAbbreviation) {
      return yes ? "Y" : "N";
    }
    if (useMixedCase) {
      return yes ? "Yes" : "No";
    }
    return yes ? "YES" : "NO";
  }
}
