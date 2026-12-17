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
package org.stressframework.db.mongodb;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.bson.types.Decimal128;

/**
 * Converts between Stampede records (plain maps of Java values) and BSON
 * documents.
 *
 * <p>Going in, nested maps become {@link Document}s, {@link Instant}s and
 * {@link LocalDate}s become BSON dates (UTC midnight for a date). Coming
 * out, documents become ordinary maps, BSON dates become {@link Instant}s
 * and {@link Decimal128} becomes {@link java.math.BigDecimal}, so records
 * read back compare equal to the ones that were written.
 */
public final class MongoValues {

  private MongoValues() {
  }

  /** A record as a BSON document. */
  public static Document toDocument(Map<String, Object> record) {
    Document d = new Document();
    for (Map.Entry<String, Object> e : record.entrySet()) {
      d.put(e.getKey(), toBson(e.getValue()));
    }
    return d;
  }

  /** One value in the form the driver stores. */
  @SuppressWarnings("unchecked")
  public static Object toBson(Object v) {
    if (v instanceof Map) {
      return toDocument((Map<String, Object>) v);
    }
    if (v instanceof List) {
      List<Object> out = new ArrayList<>();
      for (Object o : (List<Object>) v) {
        out.add(toBson(o));
      }
      return out;
    }
    if (v instanceof Instant) {
      return Date.from((Instant) v);
    }
    if (v instanceof LocalDate) {
      return Date.from(((LocalDate) v).atStartOfDay(ZoneOffset.UTC).toInstant());
    }
    return v;
  }

  /** A document read from the database as a plain record. */
  @SuppressWarnings("unchecked")
  public static Map<String, Object> toRecord(Map<String, Object> doc) {
    if (doc == null) {
      return null;
    }
    Map<String, Object> r = new LinkedHashMap<>();
    for (Map.Entry<String, Object> e : doc.entrySet()) {
      r.put(e.getKey(), fromBson(e.getValue()));
    }
    return r;
  }

  /** One stored value as a plain Java value. */
  @SuppressWarnings("unchecked")
  public static Object fromBson(Object v) {
    if (v instanceof Map) {
      return toRecord((Map<String, Object>) v);
    }
    if (v instanceof List) {
      List<Object> out = new ArrayList<>();
      for (Object o : (List<Object>) v) {
        out.add(fromBson(o));
      }
      return out;
    }
    if (v instanceof Date) {
      return ((Date) v).toInstant();
    }
    if (v instanceof Decimal128) {
      return ((Decimal128) v).bigDecimalValue();
    }
    return v;
  }
}
