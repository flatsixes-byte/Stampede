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
package org.stressframework.db.querygen;

import java.util.List;
import java.util.Random;
import java.util.Set;

import org.w3c.dom.Element;

import org.stressframework.core.TestData;
import org.stressframework.util.PathExpander;
import org.stressframework.util.XmlUtils;

/**
 * The {@code <query-generation>} element of a database test file. Query
 * generation is off unless the element is present (and not
 * {@code enabled="false"}).
 *
 * <pre>
 * &lt;query-generation&gt;
 *   &lt;kinds&gt;simple, complex&lt;/kinds&gt;     &lt;!-- or: key eq range prefix and and-range or in top group --&gt;
 *   &lt;count&gt;20&lt;/count&gt;                 &lt;!-- queries to generate (LoadTester, QueryTester) --&gt;
 *   &lt;sample-size&gt;500&lt;/sample-size&gt;     &lt;!-- records sampled to build them from --&gt;
 *   &lt;output&gt;${STRESS_HOME}/target/generated-queries.xml&lt;/output&gt;  &lt;!-- optional --&gt;
 *   &lt;weight&gt;10&lt;/weight&gt;               &lt;!-- CRUDTester mix: weight of the query operation --&gt;
 *   &lt;seed&gt;42&lt;/seed&gt;                    &lt;!-- optional: the same queries every run --&gt;
 * &lt;/query-generation&gt;
 * </pre>
 */
public final class QueryGenerationConfig {

  public static final String ELEMENT = "query-generation";

  private final Set<QueryGenerator.Kind> kinds;
  private final int count;
  private final int sampleSize;
  private final String output;
  private final int weight;
  private final Long seed;

  public QueryGenerationConfig(Set<QueryGenerator.Kind> kinds, int count, int sampleSize, String output,
      int weight, Long seed) {
    this.kinds = kinds;
    this.count = Math.max(1, count);
    this.sampleSize = Math.max(1, sampleSize);
    this.output = output;
    this.weight = Math.max(0, weight);
    this.seed = seed;
  }

  /** The configuration in a test file, or null if query generation is not enabled. */
  public static QueryGenerationConfig fromTestData(TestData data) {
    List<Element> elements = data.getElements(ELEMENT);
    if (elements.isEmpty()) {
      return null;
    }
    Element e = elements.get(0);
    if (!XmlUtils.parseBoolean(e.getAttribute("enabled"), true)) {
      return null;
    }
    return fromElement(e);
  }

  public static QueryGenerationConfig fromElement(Element e) {
    String output = XmlUtils.childText(e, "output");
    String seed = XmlUtils.childText(e, "seed");
    return new QueryGenerationConfig(
        QueryGenerator.Kind.parse(XmlUtils.childText(e, "kinds")),
        XmlUtils.parseInt(XmlUtils.childText(e, "count"), 20),
        XmlUtils.parseInt(XmlUtils.childText(e, "sample-size"), 500),
        output == null || output.isEmpty() ? null : PathExpander.expand(output),
        XmlUtils.parseInt(XmlUtils.childText(e, "weight"), 10),
        seed == null || seed.isEmpty() ? null : Long.parseLong(seed.trim()));
  }

  public Set<QueryGenerator.Kind> getKinds() {
    return kinds;
  }

  public int getCount() {
    return count;
  }

  public int getSampleSize() {
    return sampleSize;
  }

  /** The file to write the generated queries to, or null. */
  public String getOutput() {
    return output;
  }

  public int getWeight() {
    return weight;
  }

  /** A random source: seeded if a seed was given. */
  public Random newRandom() {
    return seed == null ? new Random() : new Random(seed);
  }
}
