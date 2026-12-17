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

/**
 * The important parts of a MongoDB explain plan: the plan stages (such as
 * {@code IXSCAN} or {@code COLLSCAN}), and how many index keys and documents
 * were examined to return how many results. Works for find and aggregate
 * explains, on a replica set or a sharded cluster.
 */
final class MongoExplain {

  final List<String> stages = new ArrayList<>();
  long returned = -1;
  long keysExamined = -1;
  long docsExamined = -1;
  long millis = -1;

  private MongoExplain() {
  }

  static MongoExplain summarize(Document explain) {
    MongoExplain e = new MongoExplain();
    e.walk(explain, false);
    return e;
  }

  @SuppressWarnings("unchecked")
  private void walk(Object node, boolean inRejectedPlans) {
    if (node instanceof Map) {
      Map<String, Object> m = (Map<String, Object>) node;
      Object stage = m.get("stage");
      if (!inRejectedPlans && stage instanceof String && !stages.contains(stage)) {
        stages.add((String) stage);
      }
      Object stats = m.get("executionStats");
      if (stats instanceof Map && returned < 0) {
        Map<String, Object> s = (Map<String, Object>) stats;
        returned = number(s.get("nReturned"));
        keysExamined = number(s.get("totalKeysExamined"));
        docsExamined = number(s.get("totalDocsExamined"));
        millis = number(s.get("executionTimeMillis"));
      }
      for (Map.Entry<String, Object> child : m.entrySet()) {
        if (!child.getKey().equals("executionStats")) {
          walk(child.getValue(), inRejectedPlans || child.getKey().equals("rejectedPlans"));
        }
      }
    } else if (node instanceof List) {
      for (Object o : (List<Object>) node) {
        walk(o, inRejectedPlans);
      }
    }
  }

  private static long number(Object o) {
    return o instanceof Number ? ((Number) o).longValue() : -1;
  }

  /** True if the winning plan reads the whole collection rather than using an index. */
  boolean isCollectionScan() {
    return stages.contains("COLLSCAN");
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder("plan ").append(stages.isEmpty() ? "?" : String.join(" > ", stages));
    if (returned >= 0) {
      sb.append(", returned ").append(returned);
    }
    if (keysExamined >= 0) {
      sb.append(", keys examined ").append(keysExamined);
    }
    if (docsExamined >= 0) {
      sb.append(", docs examined ").append(docsExamined);
    }
    if (millis >= 0) {
      sb.append(", ").append(millis).append(" ms");
    }
    if (isCollectionScan()) {
      sb.append(" - COLLECTION SCAN (no index used)");
    }
    return sb.toString();
  }
}
