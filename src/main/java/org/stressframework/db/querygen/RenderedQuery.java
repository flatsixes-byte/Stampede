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

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** A generated query in the adapter's language, ready to run. */
public final class RenderedQuery {

  private final String name;
  private final GeneratedQuery query;
  private final String text;
  private final Map<String, Object> params;
  private final long results;

  public RenderedQuery(String name, GeneratedQuery query, String text, Map<String, Object> params, long results) {
    this.name = name;
    this.query = query;
    this.text = text;
    this.params = Collections.unmodifiableMap(new LinkedHashMap<>(params));
    this.results = results;
  }

  /** A unique name such as {@code gen-03-and-status-city}. */
  public String getName() {
    return name;
  }

  public GeneratedQuery getQuery() {
    return query;
  }

  public String getText() {
    return text;
  }

  /** Placeholder values, by name. */
  public Map<String, Object> getParams() {
    return params;
  }

  /** Results the query returned when it was checked, or -1 if not checked. */
  public long getResults() {
    return results;
  }

  /** The least number of results it must return: 1, since it was built from a real record. */
  public long getMinResults() {
    return 1;
  }

  /** The most it can return when that is known (a sorted, limited query), else {@link Long#MAX_VALUE}. */
  public long getMaxResults() {
    return query.getLimit() > 0 ? query.getLimit() : Long.MAX_VALUE;
  }

  public RenderedQuery withResults(long n) {
    return new RenderedQuery(name, query, text, params, n);
  }
}
