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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.UUID;

/**
 * The type a generated field value is converted to before it is handed to
 * an adapter. Typed values matter: many databases treat the string
 * {@code "42"} and the number {@code 42} differently.
 *
 * <p>Java types produced: STRING {@link String}, INT {@link Integer}, LONG
 * {@link Long}, DOUBLE {@link Double}, DECIMAL {@link BigDecimal}, BOOLEAN
 * {@link Boolean}, TIMESTAMP {@link Instant}, DATE {@link LocalDate}, UUID
 * {@link UUID}; AUTO picks long, double or boolean if the text looks like
 * one, otherwise string.
 */
public enum FieldType {
  STRING, INT, LONG, DOUBLE, DECIMAL, BOOLEAN, TIMESTAMP, DATE, UUID, AUTO;

  /** Parses a type name such as {@code int}, {@code integer}, {@code timestamp}; default STRING. */
  public static FieldType parse(String name) {
    if (name == null || name.trim().isEmpty()) {
      return STRING;
    }
    switch (name.trim().toLowerCase(Locale.ROOT)) {
      case "int": case "integer": return INT;
      case "long": case "bigint": return LONG;
      case "double": case "float": case "number": return DOUBLE;
      case "decimal": case "bigdecimal": case "numeric": return DECIMAL;
      case "boolean": case "bool": return BOOLEAN;
      case "timestamp": case "datetime": case "instant": return TIMESTAMP;
      case "date": return DATE;
      case "uuid": return UUID;
      case "auto": return AUTO;
      case "string": case "text": case "varchar": return STRING;
      default: throw new IllegalArgumentException("unknown field type: " + name);
    }
  }

  /** Converts generated text to this type. Blank text gives null for every type but STRING. */
  public Object convert(String text) {
    if (text == null) {
      return null;
    }
    if (this == STRING) {
      return text;
    }
    String t = text.trim();
    if (t.isEmpty() || t.equalsIgnoreCase("null")) {
      return null;
    }
    try {
      switch (this) {
        case INT: return Integer.valueOf(t);
        case LONG: return Long.valueOf(t);
        case DOUBLE: return Double.valueOf(t);
        case DECIMAL: return new BigDecimal(t);
        case BOOLEAN: return parseBoolean(t);
        case TIMESTAMP: return parseInstant(t);
        case DATE: return LocalDate.parse(t.length() > 10 ? t.substring(0, 10) : t);
        case UUID: return java.util.UUID.fromString(t);
        case AUTO: return auto(t);
        default: return t;
      }
    } catch (RuntimeException e) {
      throw new IllegalArgumentException("cannot convert '" + text + "' to " + this, e);
    }
  }

  private static Boolean parseBoolean(String t) {
    switch (t.toLowerCase(Locale.ROOT)) {
      case "true": case "yes": case "y": case "1": return Boolean.TRUE;
      case "false": case "no": case "n": case "0": return Boolean.FALSE;
      default: throw new IllegalArgumentException("not a boolean: " + t);
    }
  }

  /**
   * Accepts ISO instants ({@code 2026-01-02T03:04:05Z}), offset date-times,
   * local date-times (taken as UTC) and epoch milliseconds.
   */
  static Instant parseInstant(String t) {
    if (t.chars().allMatch(Character::isDigit)) {
      return Instant.ofEpochMilli(Long.parseLong(t));
    }
    try {
      return Instant.parse(t);
    } catch (DateTimeParseException e) {
      // try the next form
    }
    try {
      return OffsetDateTime.parse(t).toInstant();
    } catch (DateTimeParseException e) {
      // try the next form
    }
    return LocalDateTime.parse(t.replace(' ', 'T')).toInstant(ZoneOffset.UTC);
  }

  private static Object auto(String t) {
    if (t.matches("-?\\d{1,18}")) {
      return Long.valueOf(t);
    }
    if (t.matches("-?\\d*\\.\\d+([eE][-+]?\\d+)?")) {
      return Double.valueOf(t);
    }
    if (t.equalsIgnoreCase("true") || t.equalsIgnoreCase("false")) {
      return Boolean.valueOf(t);
    }
    return t;
  }
}
