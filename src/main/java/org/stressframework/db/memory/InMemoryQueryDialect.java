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
package org.stressframework.db.memory;

import java.util.Map;

import org.stressframework.db.querygen.GeneratedQuery;
import org.stressframework.db.querygen.QueryDialect;

/**
 * Writes generated queries in the in-memory adapter's language
 * ({@code field op :param and ...}). It has comparisons and AND only, so
 * OR, IN, prefix, sorted and grouped queries are not generated for it.
 */
public class InMemoryQueryDialect implements QueryDialect {

  @Override
  public boolean supports(Feature feature) {
    return feature == Feature.RANGE || feature == Feature.NOT_EQUAL;
  }

  @Override
  public String render(GeneratedQuery query, Map<String, Object> params) {
    if (query.isOr() || query.getSortField() != null || query.getGroupBy() != null) {
      throw new IllegalArgumentException("in-memory queries support AND conditions only");
    }
    if (query.getConditions().isEmpty()) {
      return "*";
    }
    StringBuilder sb = new StringBuilder();
    for (GeneratedQuery.Condition c : query.getConditions()) {
      if (c.getOp() == GeneratedQuery.Op.IN || c.getOp() == GeneratedQuery.Op.PREFIX) {
        throw new IllegalArgumentException("in-memory queries do not support " + c.getOp());
      }
      if (!c.getField().matches("[\\w.]+")) {
        throw new IllegalArgumentException("field name " + c.getField() + " cannot be used in an in-memory query");
      }
      String name = "p" + params.size();
      params.put(name, c.getValue());
      if (sb.length() > 0) {
        sb.append(" and ");
      }
      sb.append(c.getField()).append(' ').append(c.getOp().symbol()).append(" :").append(name);
    }
    return sb.toString();
  }
}
