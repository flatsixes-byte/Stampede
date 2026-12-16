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
package org.stressframework.util;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Expands variables in paths and other configuration values.
 *
 * <p>Two forms are supported:
 * <ul>
 *   <li>{@code ${NAME}} - looked up as a system property, then as an
 *       environment variable. Unknown names are left untouched.</li>
 *   <li>Bare legacy tokens ({@code STRESS_HOME}, {@code QA_HOME},
 *       {@code QA_TESTDATA}, {@code TMP_DIR}) as used by older config
 *       files. They are replaced only when a value is defined, so a missing
 *       property no longer causes a NullPointerException.</li>
 * </ul>
 * {@code TMP_DIR} falls back to {@code java.io.tmpdir} when not set.
 */
public final class PathExpander {

  /** Bare tokens recognised for compatibility with existing config files. */
  public static final String[] LEGACY_TOKENS = {"STRESS_HOME", "QA_HOME", "QA_TESTDATA", "TMP_DIR"};

  private static final Pattern VARIABLE = Pattern.compile("\\$\\{([^}]+)}");

  private PathExpander() {
  }

  public static String expand(String value) {
    if (value == null || value.isEmpty()) {
      return value;
    }

    Matcher m = VARIABLE.matcher(value);
    StringBuffer sb = new StringBuffer();
    while (m.find()) {
      String replacement = lookup(m.group(1));
      m.appendReplacement(sb, Matcher.quoteReplacement(replacement != null ? replacement : m.group(0)));
    }
    m.appendTail(sb);
    String result = sb.toString();

    for (String token : LEGACY_TOKENS) {
      if (result.contains(token)) {
        String replacement = lookup(token);
        if (replacement != null) {
          result = result.replace(token, replacement);
        }
      }
    }
    return result;
  }

  /** Looks a name up as a system property, then as an environment variable. */
  public static String lookup(String name) {
    String value = System.getProperty(name);
    if (value == null) {
      value = System.getenv(name);
    }
    if (value == null && "TMP_DIR".equals(name)) {
      value = System.getProperty("java.io.tmpdir");
    }
    if (value == null && "STRESS_HOME".equals(name)) {
      value = System.getProperty("QA_HOME");
    }
    return value;
  }
}
