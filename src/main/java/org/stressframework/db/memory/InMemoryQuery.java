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
package org.stressframework.db.memory;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.stressframework.db.Records;

/**
 * The in-memory adapter's query language: {@code *} (everything) or
 * conditions joined by {@code and}, each {@code field op value} where op is
 * one of {@code = != < <= > >=} and value is a {@code :param}, a quoted
 * string, a number, {@code true}, {@code false} or {@code null}.
 *
 * <pre>qty &gt;= :min and status = 'NEW' and address.city != null</pre>
 */
final class InMemoryQuery {

  private static final Pattern CONDITION = Pattern.compile("^\\s*([\\w.]+)\\s*(>=|<=|!=|=|>|<)\\s*(.+?)\\s*$");
  private static final Pattern AND = Pattern.compile("(?i)\\s+and\\s+");

  private static final class Condition {
    final String field;
    final String op;
    final String operand;

    Condition(String field, String op, String operand) {
      this.field = field;
      this.op = op;
      this.operand = operand;
    }
  }

  private final List<Condition> conditions;

  private InMemoryQuery(List<Condition> conditions) {
    this.conditions = conditions;
  }

  static InMemoryQuery parse(String text) {
    String t = text == null ? "" : text.trim();
    if (t.isEmpty() || t.equals("*")) {
      return new InMemoryQuery(Collections.<Condition>emptyList());
    }
    List<Condition> list = new ArrayList<>();
    for (String part : AND.split(t)) {
      Matcher m = CONDITION.matcher(part);
      if (!m.matches()) {
        throw new IllegalArgumentException("cannot parse query condition '" + part
            + "' (expected: field op value, e.g. qty >= :min)");
      }
      list.add(new Condition(m.group(1), m.group(2), m.group(3)));
    }
    return new InMemoryQuery(list);
  }

  boolean matches(Map<String, Object> record, Map<String, Object> params) {
    for (Condition c : conditions) {
      Object actual = Records.getPath(record, c.field);
      Object wanted = operand(c.operand, params);
      if (!test(actual, c.op, wanted)) {
        return false;
      }
    }
    return true;
  }

  private static boolean test(Object actual, String op, Object wanted) {
    switch (op) {
      case "=": return Records.valuesEqual(wanted, actual);
      case "!=": return !Records.valuesEqual(wanted, actual);
      default:
        if (actual == null || wanted == null) {
          return false;
        }
        int cmp = Records.compareValues(actual, wanted);
        switch (op) {
          case "<": return cmp < 0;
          case "<=": return cmp <= 0;
          case ">": return cmp > 0;
          default: return cmp >= 0;
        }
    }
  }

  private static Object operand(String text, Map<String, Object> params) {
    if (text.startsWith(":")) {
      String name = text.substring(1);
      if (params == null || !params.containsKey(name)) {
        throw new IllegalArgumentException("query parameter :" + name + " has no value");
      }
      return params.get(name);
    }
    if ((text.startsWith("'") && text.endsWith("'") || text.startsWith("\"") && text.endsWith("\""))
        && text.length() >= 2) {
      return text.substring(1, text.length() - 1);
    }
    if (text.equalsIgnoreCase("null")) {
      return null;
    }
    if (text.equalsIgnoreCase("true") || text.equalsIgnoreCase("false")) {
      return Boolean.valueOf(text);
    }
    try {
      return new BigDecimal(text);
    } catch (NumberFormatException e) {
      return text;
    }
  }
}
