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
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.bson.Document;
import org.bson.json.JsonParseException;

/**
 * A parsed MongoDB query from a test file. The text is MongoDB Extended
 * JSON in one of three shapes:
 *
 * <ul>
 *   <li>a filter: {@code {"status": ":status", "qty": {"$gte": ":min"}}}</li>
 *   <li>a find with options: {@code {"filter": {...}, "sort": {...},
 *       "projection": {...}, "limit": 10, "skip": 0, "hint": {...}}}; used
 *       when the top-level keys include {@code filter} and are all from
 *       that list</li>
 *   <li>an aggregation pipeline: {@code [{"$match": {...}}, {"$group": {...}}]}</li>
 * </ul>
 *
 * <p>A string value that is exactly {@code :name} is a placeholder and is
 * replaced with the typed parameter {@code name}, so values keep their type
 * (a number stays a number) and are never spliced into the JSON text. Write
 * {@code ::text} for a literal string starting with a colon. A placeholder
 * with no parameter is an error.
 *
 * <p>Parsed queries are immutable; {@link #bind} returns a new copy.
 */
public final class MongoQuery {

  private static final Set<String> FIND_KEYS =
      new HashSet<>(Arrays.asList("filter", "projection", "sort", "limit", "skip", "hint"));
  private static final Pattern PLACEHOLDER = Pattern.compile(":([A-Za-z_][A-Za-z0-9_.\\-]*)");

  /** Which form the query took. */
  public enum Kind { FIND, AGGREGATE }

  private final Kind kind;
  private final Document find;
  private final List<Object> pipeline;

  private MongoQuery(Kind kind, Document find, List<Object> pipeline) {
    this.kind = kind;
    this.find = find;
    this.pipeline = pipeline;
  }

  /** Parses query text; throws {@link IllegalArgumentException} if it is not valid JSON of a supported shape. */
  public static MongoQuery parse(String text) {
    String t = text == null ? "" : text.trim();
    if (t.isEmpty() || t.equals("*")) {
      return new MongoQuery(Kind.FIND, new Document("filter", new Document()), null);
    }
    try {
      if (t.startsWith("[")) {
        List<Object> stages = Document.parse("{\"p\": " + t + "}").getList("p", Object.class);
        for (Object s : stages) {
          if (!(s instanceof Document)) {
            throw new IllegalArgumentException("each pipeline stage must be a JSON object: " + t);
          }
        }
        return new MongoQuery(Kind.AGGREGATE, null, stages);
      }
      Document d = Document.parse(t);
      if (d.containsKey("filter") && FIND_KEYS.containsAll(d.keySet())) {
        return new MongoQuery(Kind.FIND, d, null);
      }
      return new MongoQuery(Kind.FIND, new Document("filter", d), null);
    } catch (JsonParseException | org.bson.BsonInvalidOperationException e) {
      throw new IllegalArgumentException("not a valid MongoDB query (" + e.getMessage() + "): " + t, e);
    }
  }

  public Kind getKind() {
    return kind;
  }

  /** The find, with placeholders replaced: keys filter and optionally projection, sort, limit, skip, hint. */
  public Document bindFind(Map<String, Object> params) {
    if (kind != Kind.FIND) {
      throw new IllegalStateException("not a find query");
    }
    return (Document) bind(find, params);
  }

  /** The pipeline stages, with placeholders replaced. */
  @SuppressWarnings("unchecked")
  public List<Document> bindPipeline(Map<String, Object> params) {
    if (kind != Kind.AGGREGATE) {
      throw new IllegalStateException("not an aggregation");
    }
    return (List<Document>) bind(pipeline, params);
  }

  /** A copy of {@code v} with every {@code :name} string replaced by its parameter. */
  @SuppressWarnings("unchecked")
  static Object bind(Object v, Map<String, Object> params) {
    if (v instanceof Map) {
      Document out = new Document();
      for (Map.Entry<String, Object> e : ((Map<String, Object>) v).entrySet()) {
        out.put(e.getKey(), bind(e.getValue(), params));
      }
      return out;
    }
    if (v instanceof List) {
      List<Object> out = new ArrayList<>();
      for (Object o : (List<Object>) v) {
        out.add(bind(o, params));
      }
      return out;
    }
    if (v instanceof String) {
      String s = (String) v;
      if (s.startsWith("::")) {
        return s.substring(1);
      }
      Matcher m = PLACEHOLDER.matcher(s);
      if (m.matches()) {
        String name = m.group(1);
        if (params == null || !params.containsKey(name)) {
          throw new IllegalArgumentException("no parameter for placeholder :" + name);
        }
        return MongoValues.toBson(params.get(name));
      }
    }
    return v;
  }
}
