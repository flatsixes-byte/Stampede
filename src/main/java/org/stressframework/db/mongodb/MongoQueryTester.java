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

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.stressframework.db.QueryTester;

/**
 * {@code QueryTester} with MongoDB query options, query types and explain
 * plans. Queries are written as in the {@code mongodb} adapter (a filter, a
 * find with sort/limit/projection, or a pipeline) and can be generated
 * ({@code <query-generation>}) or read from a file, as in
 * {@code QueryTester}.
 *
 * <pre>
 * &lt;query name="by-status" weight="5" max-time-ms="500" batch-size="200"
 *        read-preference="secondaryPreferred" explain="true" require-index="true"&gt;
 *   &lt;text&gt;{"status": ":status"}&lt;/text&gt;
 *   &lt;param name="status" type="string"&gt;${__STATUS__}&lt;/param&gt;
 * &lt;/query&gt;
 * &lt;query name="count-big" type="count"&gt;&lt;text&gt;{"qty": {"$gte": 90}}&lt;/text&gt;&lt;/query&gt;
 * &lt;query name="cities" type="distinct" field="address.city"&gt;&lt;text&gt;{}&lt;/text&gt;&lt;/query&gt;
 * </pre>
 *
 * <table>
 *   <caption>query attributes (defaults from test parameters of the same name)</caption>
 *   <tr><td>type</td><td>{@code auto} (find or aggregate from the text), {@code find},
 *       {@code aggregate}, {@code count} (countDocuments; the count is the result) or
 *       {@code distinct} (with {@code field}; the distinct values are the results)</td></tr>
 *   <tr><td>max-time-ms</td><td>server-side time limit; going over is a TIMEOUT failure</td></tr>
 *   <tr><td>batch-size</td><td>documents per cursor batch</td></tr>
 *   <tr><td>allow-disk-use</td><td>let large sorts and aggregations spill to disk</td></tr>
 *   <tr><td>comment</td><td>shown in the server's logs and profiler</td></tr>
 *   <tr><td>read-preference</td><td>{@code primary}, {@code secondaryPreferred}, {@code nearest}, ...</td></tr>
 *   <tr><td>explain</td><td>log the query plan once at start-up: stages (IXSCAN, COLLSCAN, ...), keys and
 *       documents examined, documents returned</td></tr>
 *   <tr><td>require-index</td><td>fail at start-up if the plan is a collection scan</td></tr>
 * </table>
 *
 * Test parameters {@code read-preference} and {@code read-concern} apply to
 * all queries. The adapter defaults to {@code mongodb}.
 */
public class MongoQueryTester extends QueryTester {

  public static final String TEST_TYPE = "MongoQueryTester";

  /** Queries already explained in this run, so each plan is logged once and not by every thread. */
  private static final Set<String> EXPLAINED = ConcurrentHashMap.newKeySet();

  private MongoTestSupport support;
  private MongoQueryRunner.Options defaults;
  private final Map<QueryDef, MongoQueryRunner.Options> options = new HashMap<>();

  @Override
  public String getTestType() {
    return TEST_TYPE;
  }

  @Override
  protected String defaultAdapterName() {
    return MongoDbAdapter.NAME;
  }

  @Override
  protected void setUp() throws Exception {
    support = MongoTestSupport.from(testData, TEST_TYPE);
    String disk = testData.getParameter("allow-disk-use");
    defaults = new MongoQueryRunner.Options("auto", null,
        testData.getIntParameter("max-time-ms", 0),
        testData.getIntParameter("batch-size", 0),
        disk == null ? null : testData.getBooleanParameter("allow-disk-use", false),
        testData.getParameter("comment"),
        null,
        testData.getBooleanParameter("explain", false),
        testData.getBooleanParameter("require-index", false));
    super.setUp();
    for (QueryDef q : getQueries()) {
      options.put(q, MongoQueryRunner.Options.from(q.getElement(), defaults));
    }
    explainQueries();
  }

  /** Logs each query's plan once per run; fails if an index is required and not used. */
  private void explainQueries() throws Exception {
    boolean any = false;
    for (QueryDef q : getQueries()) {
      MongoQueryRunner.Options o = options.get(q);
      any |= o.explain || o.requireIndex;
    }
    if (!any) {
      return;
    }
    connection.beforeIteration();
    try {
      MongoDbAdapter m = support.mongo(adapter());
      for (QueryDef q : getQueries()) {
        MongoQueryRunner.Options o = options.get(q);
        if (!(o.explain || o.requireIndex) || o.type.equals("distinct")
            || !EXPLAINED.add(getOperationName() + "|" + q.getName())) {
          continue;
        }
        MongoExplain plan = MongoExplain.summarize(MongoQueryRunner.explain(
            support.collection(m, target), m.parseQuery(generateText(q, 0)), generateParams(q, 0), o));
        String line = "explain " + q.getName() + ": " + plan;
        message(line);
        logMessage(line);
        if (o.requireIndex && plan.isCollectionScan()) {
          throw new IllegalStateException("query " + q.getName() + " does a collection scan but require-index is"
              + " set; create an index for it (SetupTester: index {...})");
        }
      }
    } finally {
      connection.afterIteration();
    }
  }

  /** Forgets which queries were explained (for tests). */
  static void resetExplained() {
    EXPLAINED.clear();
  }

  @Override
  protected long runQuery(QueryDef q, String text, Map<String, Object> params) {
    MongoDbAdapter m = support.mongo(adapter());
    MongoQueryRunner.Options o = options.getOrDefault(q, defaults);
    return MongoQueryRunner.run(support.collection(m, target), support.session(m), m.parseQuery(text), params, o);
  }

  @Override
  public void disconnect() {
    if (support != null) {
      support.close();
    }
    super.disconnect();
  }
}
