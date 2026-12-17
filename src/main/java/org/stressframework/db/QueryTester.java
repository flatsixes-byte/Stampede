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

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import org.w3c.dom.Element;

import org.stressframework.util.XmlUtils;

/**
 * Runs a weighted mix of named queries. Each iteration picks one query by
 * weight, generates its parameters, runs it (reading every result) and
 * checks the number of results is in the expected range. Every query has
 * its own statistics ({@code <operation>.<query name>}).
 *
 * <pre>
 * &lt;queries&gt;
 *   &lt;query name="by-customer" weight="3" min-results="0" max-results="50"&gt;
 *     &lt;text&gt;{"customer": ":name"}&lt;/text&gt;          &lt;!-- in the adapter's query language --&gt;
 *     &lt;param name="name" type="string"&gt;${__NAME__}&lt;/param&gt;
 *   &lt;/query&gt;
 *   &lt;query name="big-orders" weight="1" min-results="1"&gt;
 *     &lt;text&gt;qty &amp;gt;= :min&lt;/text&gt;
 *     &lt;param name="min" type="int"&gt;90&lt;/param&gt;
 *   &lt;/query&gt;
 * &lt;/queries&gt;
 * </pre>
 *
 * The query text is passed to the adapter as-is, apart from built-ins and
 * generator tokens ({@code ${...}}), which are expanded each time.
 */
public class QueryTester extends DatabaseTester {

  public static final String TEST_TYPE = "QueryTester";

  /** One named query of the mix. */
  static final class QueryDef {
    final String name;
    final String text;
    final int weight;
    final long minResults;
    final long maxResults;
    final List<FieldSpec> params;

    QueryDef(String name, String text, int weight, long minResults, long maxResults, List<FieldSpec> params) {
      this.name = name;
      this.text = text;
      this.weight = weight;
      this.minResults = minResults;
      this.maxResults = maxResults;
      this.params = params;
    }
  }

  private final List<QueryDef> queries = new ArrayList<>();
  private int totalWeight;

  @Override
  public String getTestType() {
    return TEST_TYPE;
  }

  @Override
  protected void setUp() {
    for (Element list : testData.getElements("queries")) {
      int n = 0;
      for (Element q : XmlUtils.childElements(list, "query")) {
        n++;
        String name = q.getAttribute("name").isEmpty() ? "query-" + n : q.getAttribute("name");
        String text = XmlUtils.childText(q, "text");
        if (text == null) {
          text = XmlUtils.getText(q);
        }
        if (text == null || text.isEmpty()) {
          throw new IllegalArgumentException("query " + name + " has no text");
        }
        List<FieldSpec> params = new ArrayList<>();
        for (Element p : XmlUtils.childElements(q, "param")) {
          params.add(FieldSpec.fromElement(p));
        }
        int weight = XmlUtils.parseInt(q.getAttribute("weight"), 1);
        long min = XmlUtils.parseLong(q.getAttribute("min-results"), 0);
        long max = XmlUtils.parseLong(q.getAttribute("max-results"), Long.MAX_VALUE);
        if (weight > 0) {
          queries.add(new QueryDef(name, text, weight, min, max, Collections.unmodifiableList(params)));
          totalWeight += weight;
        }
      }
    }
    if (queries.isEmpty()) {
      throw new IllegalArgumentException("QueryTester needs <queries> with at least one <query>");
    }
  }

  @Override
  protected boolean runDatabaseIteration(long iteration) throws Exception {
    QueryDef q = pick();
    Map<String, Object> params = new LinkedHashMap<>();
    for (FieldSpec p : q.params) {
      params.put(p.getName(), generator.value(p, iteration));
    }
    String text = generator.expand(q.text, iteration);
    return timed(q.name, () -> {
      long n = adapter().query(target, text, params);
      if (n < q.minResults || n > q.maxResults) {
        verificationFailed("query " + q.name + " returned " + n + " results; expected "
            + q.minResults + ".." + (q.maxResults == Long.MAX_VALUE ? "any" : Long.toString(q.maxResults)));
        return false;
      }
      return true;
    });
  }

  private QueryDef pick() {
    if (queries.size() == 1) {
      return queries.get(0);
    }
    int r = ThreadLocalRandom.current().nextInt(totalWeight);
    for (QueryDef q : queries) {
      r -= q.weight;
      if (r < 0) {
        return q;
      }
    }
    return queries.get(0);
  }
}
