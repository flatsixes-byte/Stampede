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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.bson.json.JsonMode;
import org.bson.json.JsonWriterSettings;
import org.bson.types.ObjectId;

import org.stressframework.db.querygen.GeneratedQuery;
import org.stressframework.db.querygen.GeneratedQuery.Condition;
import org.stressframework.db.querygen.QueryDialect;

/**
 * Writes generated queries as MongoDB queries ({@link MongoQuery} forms):
 * a filter, a find with sort and limit, or an aggregation pipeline that
 * groups and counts. Values become typed {@code :pN} placeholders; ObjectIds
 * are written inline as {@code {"$oid": ...}}. Prefix conditions become
 * anchored regular expressions, which can use an index.
 */
public class MongoQueryDialect implements QueryDialect {

  private static final JsonWriterSettings JSON = JsonWriterSettings.builder().outputMode(JsonMode.RELAXED).build();

  @Override
  public boolean supports(Feature feature) {
    return true;
  }

  @Override
  public boolean supportsValue(Object value) {
    return GeneratedQuery.typeOf(value) != null || value instanceof ObjectId;
  }

  @Override
  public String render(GeneratedQuery query, Map<String, Object> params) {
    Document filter = filter(query, params);
    if (query.getGroupBy() != null) {
      List<Document> stages = new ArrayList<>();
      if (!filter.isEmpty()) {
        stages.add(new Document("$match", filter));
      }
      stages.add(new Document("$group", new Document("_id", "$" + query.getGroupBy())
          .append("count", new Document("$sum", 1))));
      stages.add(new Document("$sort", new Document("count", -1)));
      StringBuilder sb = new StringBuilder("[");
      for (int i = 0; i < stages.size(); i++) {
        sb.append(i == 0 ? "" : ", ").append(stages.get(i).toJson(JSON));
      }
      return sb.append(']').toString();
    }
    if (query.getSortField() != null) {
      Document find = new Document("filter", filter)
          .append("sort", new Document(query.getSortField(), query.isDescending() ? -1 : 1));
      if (query.getLimit() > 0) {
        find.append("limit", query.getLimit());
      }
      return find.toJson(JSON);
    }
    return filter.toJson(JSON);
  }

  private Document filter(GeneratedQuery query, Map<String, Object> params) {
    List<Document> parts = new ArrayList<>();
    for (Condition c : query.getConditions()) {
      parts.add(condition(c, params));
    }
    if (parts.isEmpty()) {
      return new Document();
    }
    if (parts.size() == 1) {
      return parts.get(0);
    }
    if (query.isOr()) {
      return new Document("$or", parts);
    }
    Document merged = new Document();
    for (Document p : parts) {
      String field = p.keySet().iterator().next();
      Object v = p.get(field);
      Object existing = merged.get(field);
      if (existing == null) {
        merged.put(field, v);
      } else if (existing instanceof Document && v instanceof Document
          && isOperatorDoc((Document) existing) && isOperatorDoc((Document) v)
          && disjoint((Document) existing, (Document) v)) {
        ((Document) existing).putAll((Document) v);
      } else {
        return new Document("$and", parts);
      }
    }
    return merged;
  }

  private Document condition(Condition c, Map<String, Object> params) {
    String f = c.getField();
    switch (c.getOp()) {
      case EQ: return new Document(f, value(c.getValue(), params));
      case NE: return new Document(f, new Document("$ne", value(c.getValue(), params)));
      case LT: return new Document(f, new Document("$lt", value(c.getValue(), params)));
      case LTE: return new Document(f, new Document("$lte", value(c.getValue(), params)));
      case GT: return new Document(f, new Document("$gt", value(c.getValue(), params)));
      case GTE: return new Document(f, new Document("$gte", value(c.getValue(), params)));
      case IN: {
        List<Object> values = new ArrayList<>();
        for (Object v : c.getValues()) {
          values.add(value(v, params));
        }
        return new Document(f, new Document("$in", values));
      }
      case PREFIX:
        return new Document(f, new Document("$regex", value("^" + escapeRegex(String.valueOf(c.getValue())), params)));
      default:
        throw new IllegalArgumentException("unsupported operator " + c.getOp());
    }
  }

  /** A placeholder for plain values (the value goes into params); other values are written inline. */
  private static Object value(Object v, Map<String, Object> params) {
    if (GeneratedQuery.typeOf(v) == null) {
      return v;
    }
    String name = "p" + params.size();
    params.put(name, v);
    return ":" + name;
  }

  private static boolean isOperatorDoc(Document d) {
    for (String k : d.keySet()) {
      if (!k.startsWith("$")) {
        return false;
      }
    }
    return true;
  }

  private static boolean disjoint(Document a, Document b) {
    for (String k : b.keySet()) {
      if (a.containsKey(k)) {
        return false;
      }
    }
    return true;
  }

  static String escapeRegex(String s) {
    StringBuilder sb = new StringBuilder();
    for (char ch : s.toCharArray()) {
      if ("\\^$.|?*+()[]{}/-".indexOf(ch) >= 0) {
        sb.append('\\');
      }
      sb.append(ch);
    }
    return sb.toString();
  }
}
