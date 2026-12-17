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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * A database-neutral query built by {@link QueryGenerator}: conditions on
 * fields (joined by AND, or by OR), optionally sorted and limited, or
 * grouped by a field with a count per group. A {@link QueryDialect} turns
 * it into the database's own query language.
 */
public final class GeneratedQuery {

  /** Comparison operators. */
  public enum Op {
    EQ("="), NE("!="), LT("<"), LTE("<="), GT(">"), GTE(">="), IN("in"), PREFIX("starts with");

    private final String symbol;

    Op(String symbol) {
      this.symbol = symbol;
    }

    public String symbol() {
      return symbol;
    }
  }

  /** One condition: {@code field op value} (IN has several values). */
  public static final class Condition {
    private final String field;
    private final Op op;
    private final List<Object> values;

    public Condition(String field, Op op, List<Object> values) {
      this.field = field;
      this.op = op;
      this.values = Collections.unmodifiableList(new ArrayList<>(values));
    }

    public Condition(String field, Op op, Object value) {
      this(field, op, Collections.singletonList(value));
    }

    public String getField() {
      return field;
    }

    public Op getOp() {
      return op;
    }

    public List<Object> getValues() {
      return values;
    }

    public Object getValue() {
      return values.get(0);
    }

    @Override
    public String toString() {
      return field + " " + op.symbol() + " " + (op == Op.IN ? values.toString() : String.valueOf(getValue()));
    }
  }

  private final QueryGenerator.Kind kind;
  private final List<Condition> conditions;
  private final boolean or;
  private final String sortField;
  private final boolean descending;
  private final int limit;
  private final String groupBy;

  GeneratedQuery(QueryGenerator.Kind kind, List<Condition> conditions, boolean or,
      String sortField, boolean descending, int limit, String groupBy) {
    this.kind = kind;
    this.conditions = Collections.unmodifiableList(new ArrayList<>(conditions));
    this.or = or;
    this.sortField = sortField;
    this.descending = descending;
    this.limit = limit;
    this.groupBy = groupBy;
  }

  public QueryGenerator.Kind getKind() {
    return kind;
  }

  public boolean isComplex() {
    return kind.isComplex();
  }

  /** The conditions; an empty list matches everything. */
  public List<Condition> getConditions() {
    return conditions;
  }

  /** True if the conditions are joined by OR rather than AND. */
  public boolean isOr() {
    return or;
  }

  /** The field to sort by, or null. */
  public String getSortField() {
    return sortField;
  }

  public boolean isDescending() {
    return descending;
  }

  /** The maximum number of results, or 0 for no limit. */
  public int getLimit() {
    return limit;
  }

  /** The field to group by (counting each group), or null. */
  public String getGroupBy() {
    return groupBy;
  }

  /** A readable description, e.g. {@code status = SHIPPED and qty >= 10, newest 10 by ordered}. */
  public String describe() {
    StringBuilder sb = new StringBuilder();
    if (conditions.isEmpty()) {
      sb.append("all");
    }
    for (int i = 0; i < conditions.size(); i++) {
      if (i > 0) {
        sb.append(or ? " or " : " and ");
      }
      sb.append(conditions.get(i));
    }
    if (sortField != null) {
      sb.append(", ").append(descending ? "top " : "first ").append(limit).append(" by ").append(sortField);
    }
    if (groupBy != null) {
      sb.append(", count per ").append(groupBy);
    }
    return sb.toString();
  }

  @Override
  public String toString() {
    return kind.label() + ": " + describe();
  }

  /**
   * The Stampede field type name for a value ({@code string}, {@code long},
   * {@code timestamp}, ...), or null if it is not a plain value type.
   */
  public static String typeOf(Object v) {
    if (v instanceof String) {
      return "string";
    }
    if (v instanceof Integer || v instanceof Short || v instanceof Byte) {
      return "int";
    }
    if (v instanceof Long) {
      return "long";
    }
    if (v instanceof Double || v instanceof Float) {
      return "double";
    }
    if (v instanceof BigDecimal) {
      return "decimal";
    }
    if (v instanceof Boolean) {
      return "boolean";
    }
    if (v instanceof Instant) {
      return "timestamp";
    }
    if (v instanceof LocalDate) {
      return "date";
    }
    if (v instanceof UUID) {
      return "uuid";
    }
    return null;
  }

  /** The value as text that {@code typeOf(v)} parses back to the same value. */
  public static String format(Object v) {
    if (v instanceof BigDecimal) {
      return ((BigDecimal) v).toPlainString();
    }
    return String.valueOf(v);
  }
}
