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

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import com.mongodb.ExplainVerbosity;
import com.mongodb.ReadPreference;
import com.mongodb.client.AggregateIterable;
import com.mongodb.client.ClientSession;
import com.mongodb.client.DistinctIterable;
import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoCursor;
import com.mongodb.client.model.CountOptions;
import org.bson.BsonValue;
import org.bson.Document;
import org.w3c.dom.Element;

import org.stressframework.util.XmlUtils;

/** Runs {@link MongoQuery}s with MongoDB-specific options, reading every result. */
final class MongoQueryRunner {

  /** How to run a query: the attributes of a {@code <query>} element. */
  static final class Options {
    static final Options DEFAULT = new Options("auto", null, 0, 0, null, null, null, false, false);

    final String type;
    final String field;
    final int maxTimeMs;
    final int batchSize;
    final Boolean allowDiskUse;
    final String comment;
    final ReadPreference readPreference;
    final boolean explain;
    final boolean requireIndex;

    Options(String type, String field, int maxTimeMs, int batchSize, Boolean allowDiskUse, String comment,
        ReadPreference readPreference, boolean explain, boolean requireIndex) {
      this.type = type;
      this.field = field;
      this.maxTimeMs = maxTimeMs;
      this.batchSize = batchSize;
      this.allowDiskUse = allowDiskUse;
      this.comment = comment;
      this.readPreference = readPreference;
      this.explain = explain;
      this.requireIndex = requireIndex;
    }

    /** Options from a {@code <query>} element's attributes; anything missing comes from {@code defaults}. */
    static Options from(Element e, Options defaults) {
      if (e == null) {
        return defaults;
      }
      String type = attr(e, "type", defaults.type).toLowerCase(Locale.ROOT);
      if (!type.matches("auto|find|aggregate|count|distinct")) {
        throw new IllegalArgumentException("query type must be auto, find, aggregate, count or distinct, not " + type);
      }
      String field = attr(e, "field", defaults.field);
      if (type.equals("distinct") && field == null) {
        throw new IllegalArgumentException("a distinct query needs field=\"...\"");
      }
      String rp = attr(e, "read-preference", null);
      String disk = attr(e, "allow-disk-use", null);
      return new Options(type, field,
          XmlUtils.parseInt(attr(e, "max-time-ms", null), defaults.maxTimeMs),
          XmlUtils.parseInt(attr(e, "batch-size", null), defaults.batchSize),
          disk == null ? defaults.allowDiskUse : Boolean.valueOf(XmlUtils.parseBoolean(disk, false)),
          attr(e, "comment", defaults.comment),
          rp == null ? defaults.readPreference : ReadPreference.valueOf(rp),
          XmlUtils.parseBoolean(attr(e, "explain", null), defaults.explain),
          XmlUtils.parseBoolean(attr(e, "require-index", null), defaults.requireIndex));
    }

    private static String attr(Element e, String name, String def) {
      String v = e.getAttribute(name);
      return v.isEmpty() ? def : v.trim();
    }
  }

  private MongoQueryRunner() {
  }

  /** Runs the query and returns the number of results (documents, groups, distinct values or the count). */
  static long run(MongoCollection<Document> c, ClientSession s, MongoQuery q, Map<String, Object> params, Options o) {
    if (o.readPreference != null) {
      c = c.withReadPreference(o.readPreference);
    }
    String type = effectiveType(q, o);
    switch (type) {
      case "aggregate":
        return drain(aggregate(c, s, q, params, o).iterator());
      case "count": {
        Document filter = q.bindFind(params).get("filter", Document.class);
        CountOptions co = new CountOptions();
        if (o.maxTimeMs > 0) {
          co.maxTime(o.maxTimeMs, TimeUnit.MILLISECONDS);
        }
        if (o.comment != null) {
          co.comment(o.comment);
        }
        return s == null ? c.countDocuments(filter, co) : c.countDocuments(s, filter, co);
      }
      case "distinct": {
        Document filter = q.bindFind(params).get("filter", Document.class);
        DistinctIterable<BsonValue> d = s == null
            ? c.distinct(o.field, filter, BsonValue.class) : c.distinct(s, o.field, filter, BsonValue.class);
        if (o.maxTimeMs > 0) {
          d.maxTime(o.maxTimeMs, TimeUnit.MILLISECONDS);
        }
        if (o.batchSize > 0) {
          d.batchSize(o.batchSize);
        }
        long n = 0;
        try (MongoCursor<BsonValue> cursor = d.iterator()) {
          while (cursor.hasNext()) {
            cursor.next();
            n++;
          }
        }
        return n;
      }
      default:
        return drain(find(c, s, q, params, o).iterator());
    }
  }

  /** The query plan with execution statistics. */
  static Document explain(MongoCollection<Document> c, MongoQuery q, Map<String, Object> params, Options o) {
    if (effectiveType(q, o).equals("aggregate")) {
      return aggregate(c, null, q, params, o).explain(ExplainVerbosity.EXECUTION_STATS);
    }
    return find(c, null, q, params, o).explain(ExplainVerbosity.EXECUTION_STATS);
  }

  private static String effectiveType(MongoQuery q, Options o) {
    String type = o.type;
    if (type.equals("auto")) {
      type = q.getKind() == MongoQuery.Kind.AGGREGATE ? "aggregate" : "find";
    }
    if (type.equals("aggregate") != (q.getKind() == MongoQuery.Kind.AGGREGATE)) {
      throw new IllegalArgumentException(type.equals("aggregate")
          ? "type=\"aggregate\" needs a pipeline: [ {...}, ... ]" : "type=\"" + type + "\" needs a filter, not a pipeline");
    }
    return type;
  }

  private static FindIterable<Document> find(MongoCollection<Document> c, ClientSession s, MongoQuery q,
      Map<String, Object> params, Options o) {
    Document f = q.bindFind(params);
    Document filter = f.get("filter", Document.class);
    FindIterable<Document> find = s == null ? c.find(filter) : c.find(s, filter);
    if (f.containsKey("projection")) {
      find.projection(f.get("projection", Document.class));
    }
    if (f.containsKey("sort")) {
      find.sort(f.get("sort", Document.class));
    }
    if (f.containsKey("skip")) {
      find.skip(((Number) f.get("skip")).intValue());
    }
    if (f.containsKey("limit")) {
      find.limit(((Number) f.get("limit")).intValue());
    }
    if (f.containsKey("hint")) {
      find.hint(f.get("hint", Document.class));
    }
    if (o.maxTimeMs > 0) {
      find.maxTime(o.maxTimeMs, TimeUnit.MILLISECONDS);
    }
    if (o.batchSize > 0) {
      find.batchSize(o.batchSize);
    }
    if (o.allowDiskUse != null) {
      find.allowDiskUse(o.allowDiskUse);
    }
    if (o.comment != null) {
      find.comment(o.comment);
    }
    return find;
  }

  private static AggregateIterable<Document> aggregate(MongoCollection<Document> c, ClientSession s, MongoQuery q,
      Map<String, Object> params, Options o) {
    List<Document> pipeline = q.bindPipeline(params);
    AggregateIterable<Document> agg = s == null ? c.aggregate(pipeline) : c.aggregate(s, pipeline);
    if (o.maxTimeMs > 0) {
      agg.maxTime(o.maxTimeMs, TimeUnit.MILLISECONDS);
    }
    if (o.batchSize > 0) {
      agg.batchSize(o.batchSize);
    }
    if (o.allowDiskUse != null) {
      agg.allowDiskUse(o.allowDiskUse);
    }
    if (o.comment != null) {
      agg.comment(o.comment);
    }
    return agg;
  }

  private static long drain(MongoCursor<Document> cursor) {
    long n = 0;
    try (MongoCursor<Document> c = cursor) {
      while (c.hasNext()) {
        c.next();
        n++;
      }
    }
    return n;
  }
}
