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

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.stressframework.datagen.TextTemplateParser;

/**
 * Produces records from a {@link RecordSpec}. Each field template is
 * expanded by the data generator ({@code ${__NAME__}}, {@code ${AAA-NNNN}},
 * ...) after these built-in values are filled in:
 *
 * <ul>
 *   <li>{@code ${SEQ}} / {@code ${SEQ:name}} - next value of a sequence shared by all threads</li>
 *   <li>{@code ${UUID}} - a random UUID</li>
 *   <li>{@code ${THREAD}} - the tester's thread name</li>
 *   <li>{@code ${ITERATION}} - the iteration number</li>
 *   <li>{@code ${NOW}} - the current time in epoch milliseconds</li>
 * </ul>
 *
 * The generator context is shared across the fields of one record, so a
 * name and the email derived from it match. Not thread-safe: use one per
 * tester.
 */
public class RecordGenerator {

  private static final Pattern BUILT_IN = Pattern.compile("\\$\\{(SEQ(?::([\\w.-]+))?|UUID|THREAD|ITERATION|NOW)}");

  private final RecordSpec spec;
  private final TextTemplateParser parser;
  private final String threadName;

  public RecordGenerator(RecordSpec spec, TextTemplateParser parser, String threadName) {
    this.spec = spec;
    this.parser = parser == null ? new TextTemplateParser() : parser;
    this.parser.setClearContextPerDocument(false);
    this.threadName = threadName == null ? "" : threadName;
  }

  public RecordSpec getSpec() {
    return spec;
  }

  /** A complete new record. */
  public Map<String, Object> generate(long iteration) {
    parser.clearContext();
    Map<String, Object> record = new LinkedHashMap<>();
    for (FieldSpec f : spec.getFields()) {
      Records.putPath(record, f.getName(), value(f, iteration));
    }
    return record;
  }

  /** New values for the updatable fields, keyed by (dotted) field name. */
  public Map<String, Object> generateChanges(long iteration) {
    parser.clearContext();
    Map<String, Object> changes = new LinkedHashMap<>();
    for (FieldSpec f : spec.getUpdatableFields()) {
      changes.put(f.getName(), value(f, iteration));
    }
    return changes;
  }

  /** The typed value of one field. */
  public Object value(FieldSpec field, long iteration) {
    return field.getType().convert(expand(field.getTemplate(), iteration));
  }

  /** Expands built-ins and generator tokens in any text (e.g. query text or parameters). */
  public String expand(String template, long iteration) {
    if (template == null || template.isEmpty()) {
      return template;
    }
    Matcher m = BUILT_IN.matcher(template);
    StringBuffer sb = new StringBuffer();
    while (m.find()) {
      m.appendReplacement(sb, Matcher.quoteReplacement(builtIn(m.group(1), m.group(2), iteration)));
    }
    m.appendTail(sb);
    return parser.parseString(sb.toString());
  }

  private String builtIn(String token, String sequenceName, long iteration) {
    if (token.startsWith("SEQ")) {
      return Long.toString(Sequences.next(sequenceName));
    }
    switch (token) {
      case "UUID": return UUID.randomUUID().toString();
      case "THREAD": return threadName;
      case "ITERATION": return Long.toString(iteration);
      default: return Long.toString(System.currentTimeMillis());
    }
  }
}
