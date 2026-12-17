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

import java.util.Map;

/**
 * Turns a {@link GeneratedQuery} into an adapter's own query language.
 * Adapters supply one through
 * {@link org.stressframework.db.DatabaseAdapter#queryDialect()}; the
 * generator only builds queries the dialect supports.
 */
public interface QueryDialect {

  /** Query features beyond equality and AND. */
  enum Feature {
    /** {@code <}, {@code <=}, {@code >}, {@code >=} */
    RANGE,
    /** {@code !=} */
    NOT_EQUAL,
    /** conditions joined by OR */
    OR,
    /** a field equal to any of several values */
    IN,
    /** a string field starting with a prefix */
    PREFIX,
    /** sort by a field and keep the first n */
    SORT_LIMIT,
    /** group by a field and count each group */
    GROUP
  }

  boolean supports(Feature feature);

  /**
   * Whether values like this one can be used in a query. The default
   * accepts the plain types of {@link GeneratedQuery#typeOf}.
   */
  default boolean supportsValue(Object value) {
    return GeneratedQuery.typeOf(value) != null;
  }

  /**
   * The query text. Values should be {@code :name} placeholders where the
   * language allows it: put each into {@code params} (name to value) and
   * the tester supplies them, typed, when it runs the query.
   */
  String render(GeneratedQuery query, Map<String, Object> params);
}
