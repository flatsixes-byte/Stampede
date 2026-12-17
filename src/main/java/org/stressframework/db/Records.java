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
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Helpers for records, which are plain {@code Map<String, Object>} values
 * that may contain nested maps and lists. Field names may be dotted paths
 * ({@code address.city}) that address nested maps.
 */
public final class Records {

  private Records() {
  }

  /** The value at a dotted path, or null. An exact (flat) key match wins over a nested lookup. */
  @SuppressWarnings("unchecked")
  public static Object getPath(Map<String, Object> record, String path) {
    if (record == null || path == null) {
      return null;
    }
    if (record.containsKey(path)) {
      return record.get(path);
    }
    Object current = record;
    for (String part : path.split("\\.")) {
      if (!(current instanceof Map)) {
        return null;
      }
      current = ((Map<String, Object>) current).get(part);
    }
    return current;
  }

  /** Sets the value at a dotted path, creating nested maps as needed. */
  @SuppressWarnings("unchecked")
  public static void putPath(Map<String, Object> record, String path, Object value) {
    String[] parts = path.split("\\.");
    Map<String, Object> current = record;
    for (int i = 0; i < parts.length - 1; i++) {
      Object next = current.get(parts[i]);
      if (!(next instanceof Map)) {
        next = new LinkedHashMap<String, Object>();
        current.put(parts[i], next);
      }
      current = (Map<String, Object>) next;
    }
    current.put(parts[parts.length - 1], value);
  }

  /** A deep copy of nested maps and lists; leaf values are shared (they are immutable types). */
  @SuppressWarnings("unchecked")
  public static Map<String, Object> deepCopy(Map<String, Object> record) {
    if (record == null) {
      return null;
    }
    Map<String, Object> copy = new LinkedHashMap<>();
    for (Map.Entry<String, Object> e : record.entrySet()) {
      copy.put(e.getKey(), copyValue(e.getValue()));
    }
    return copy;
  }

  @SuppressWarnings("unchecked")
  private static Object copyValue(Object v) {
    if (v instanceof Map) {
      return deepCopy((Map<String, Object>) v);
    }
    if (v instanceof List) {
      List<Object> list = new ArrayList<>();
      for (Object o : (List<Object>) v) {
        list.add(copyValue(o));
      }
      return list;
    }
    return v;
  }

  /** Applies field changes (dotted paths) to a record in place. */
  public static void applyChanges(Map<String, Object> record, Map<String, Object> changes) {
    for (Map.Entry<String, Object> e : changes.entrySet()) {
      putPath(record, e.getKey(), e.getValue());
    }
  }

  /**
   * Loose equality suitable for comparing what was written with what a
   * database returns: numbers compare by value whatever their Java type,
   * date/time values by instant (to the millisecond), and anything else by
   * {@code equals} or, failing that, by string form.
   */
  public static boolean valuesEqual(Object expected, Object actual) {
    if (expected == null || actual == null) {
      return expected == actual;
    }
    if (expected instanceof Number && actual instanceof Number) {
      return compareNumbers((Number) expected, (Number) actual) == 0;
    }
    Long e = epochMillis(expected);
    Long a = epochMillis(actual);
    if (e != null && a != null) {
      return e.equals(a);
    }
    return expected.equals(actual) || expected.toString().equals(actual.toString());
  }

  /**
   * Orders two values: numbers by value, dates by instant, otherwise by
   * string form.
   */
  public static int compareValues(Object a, Object b) {
    if (a instanceof Number && b instanceof Number) {
      return compareNumbers((Number) a, (Number) b);
    }
    Long ma = epochMillis(a);
    Long mb = epochMillis(b);
    if (ma != null && mb != null) {
      return Long.compare(ma, mb);
    }
    return String.valueOf(a).compareTo(String.valueOf(b));
  }

  private static int compareNumbers(Number a, Number b) {
    return new BigDecimal(a.toString()).compareTo(new BigDecimal(b.toString()));
  }

  /** Epoch milliseconds for date/time values (local values taken as UTC), else null. */
  static Long epochMillis(Object v) {
    if (v instanceof Instant) {
      return ((Instant) v).toEpochMilli();
    }
    if (v instanceof Date) {
      return ((Date) v).getTime();
    }
    if (v instanceof OffsetDateTime) {
      return ((OffsetDateTime) v).toInstant().toEpochMilli();
    }
    if (v instanceof ZonedDateTime) {
      return ((ZonedDateTime) v).toInstant().toEpochMilli();
    }
    if (v instanceof LocalDateTime) {
      return ((LocalDateTime) v).toInstant(ZoneOffset.UTC).toEpochMilli();
    }
    if (v instanceof LocalDate) {
      return ((LocalDate) v).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli();
    }
    return null;
  }
}
