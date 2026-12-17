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

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.stressframework.db.Records;
import org.stressframework.db.querygen.GeneratedQuery.Condition;
import org.stressframework.db.querygen.GeneratedQuery.Op;
import org.stressframework.db.querygen.QueryDialect.Feature;

/**
 * Builds queries from sample records, so every query is valid for the data
 * and matches at least the record it was built from.
 *
 * <p>Each query starts from one sample record and uses that record's own
 * values: an equality on a field, a range that contains its value, a prefix
 * of one of its strings, and so on. OR and IN also use values from other
 * samples, so they match more. Nested fields are used by their dotted path.
 *
 * <table>
 *   <caption>kinds</caption>
 *   <tr><th>simple</th><td>{@code key} (the key field), {@code eq} (one field equals a value),
 *       {@code range} (a value range), {@code prefix} (a string starts with)</td></tr>
 *   <tr><th>complex</th><td>{@code and} (two equalities), {@code and-range} (equality and range),
 *       {@code or}, {@code in}, {@code top} (filter, sort, limit), {@code group} (filter, group and count)</td></tr>
 * </table>
 *
 * Kinds the adapter's {@link QueryDialect} does not support are skipped.
 */
public final class QueryGenerator {

  /** The kinds of query that can be generated. */
  public enum Kind {
    KEY("key", false, null),
    EQ("eq", false, null),
    RANGE("range", false, Feature.RANGE),
    PREFIX("prefix", false, Feature.PREFIX),
    AND("and", true, null),
    AND_RANGE("and-range", true, Feature.RANGE),
    OR("or", true, Feature.OR),
    IN("in", true, Feature.IN),
    TOP("top", true, Feature.SORT_LIMIT),
    GROUP("group", true, Feature.GROUP);

    private final String label;
    private final boolean complex;
    private final Feature requires;

    Kind(String label, boolean complex, Feature requires) {
      this.label = label;
      this.complex = complex;
      this.requires = requires;
    }

    public String label() {
      return label;
    }

    public boolean isComplex() {
      return complex;
    }

    /** The dialect feature this kind needs, or null. */
    public Feature requires() {
      return requires;
    }

    /**
     * Parses a list such as {@code "simple, or, top"}: kind names, or
     * {@code simple}, {@code complex} or {@code all}. Empty means all.
     */
    public static Set<Kind> parse(String text) {
      Set<Kind> kinds = EnumSet.noneOf(Kind.class);
      if (text == null || text.trim().isEmpty()) {
        return EnumSet.allOf(Kind.class);
      }
      for (String word : text.trim().toLowerCase(Locale.ROOT).split("[,\\s]+")) {
        switch (word) {
          case "all":
            kinds.addAll(EnumSet.allOf(Kind.class));
            break;
          case "simple":
          case "complex":
            for (Kind k : values()) {
              if (k.complex == word.equals("complex")) {
                kinds.add(k);
              }
            }
            break;
          default:
            Kind found = null;
            for (Kind k : values()) {
              if (k.label.equals(word) || k.name().equalsIgnoreCase(word)) {
                found = k;
              }
            }
            if (found == null) {
              throw new IllegalArgumentException("unknown query kind '" + word + "' (use simple, complex, all or "
                  + Arrays.toString(labels()) + ")");
            }
            kinds.add(found);
        }
      }
      return kinds;
    }

    private static String[] labels() {
      String[] l = new String[values().length];
      for (int i = 0; i < l.length; i++) {
        l[i] = values()[i].label;
      }
      return l;
    }
  }

  /** Results kept by sorted queries. */
  public static final int TOP_LIMIT = 10;

  private final QueryDialect dialect;
  private final String keyField;
  private final List<Kind> kinds;
  private final Random random;

  /**
   * @param keyField the key field (used by {@code key} queries and left out of the others), or null
   * @param kinds    the kinds wanted; those the dialect cannot express are dropped
   */
  public QueryGenerator(QueryDialect dialect, String keyField, Collection<Kind> kinds, Random random) {
    this.dialect = dialect;
    this.keyField = keyField;
    this.random = random == null ? new Random() : random;
    List<Kind> usable = new ArrayList<>();
    for (Kind k : kinds == null ? EnumSet.allOf(Kind.class) : kinds) {
      if (k.requires() == null || dialect.supports(k.requires())) {
        usable.add(k);
      }
    }
    this.kinds = Collections.unmodifiableList(usable);
  }

  /** The kinds this generator will produce. */
  public List<Kind> getKinds() {
    return kinds;
  }

  /**
   * Up to {@code count} different queries, cycling through the kinds so the
   * mix is varied. Fewer are returned if the samples do not allow more.
   */
  public List<GeneratedQuery> generate(List<Map<String, Object>> samples, int count) {
    Samples s = new Samples(samples);
    Map<String, GeneratedQuery> out = new LinkedHashMap<>();
    if (s.records.isEmpty() || kinds.isEmpty()) {
      return new ArrayList<>();
    }
    int attempts = 0;
    int k = 0;
    while (out.size() < count && attempts < count * 30) {
      attempts++;
      Kind kind = kinds.get(k++ % kinds.size());
      Map<String, Object> r = s.records.get(random.nextInt(s.records.size()));
      GeneratedQuery q = build(kind, r, s);
      if (q != null) {
        out.putIfAbsent(q.toString(), q);
      }
    }
    return new ArrayList<>(out.values());
  }

  /**
   * One query that matches {@code record}, of a random kind; {@code others}
   * supply extra values for OR and IN. Null if no kind fits the record.
   */
  public GeneratedQuery generateFor(Map<String, Object> record, List<Map<String, Object>> others) {
    List<Map<String, Object>> all = new ArrayList<>(others == null ? Collections.emptyList() : others);
    all.add(record);
    Samples s = new Samples(all);
    Map<String, Object> r = s.records.get(s.records.size() - 1);
    List<Kind> order = new ArrayList<>(kinds);
    Collections.shuffle(order, random);
    for (Kind kind : order) {
      GeneratedQuery q = build(kind, r, s);
      if (q != null) {
        return q;
      }
    }
    return null;
  }

  // ------------------------------------------------------------ building

  private GeneratedQuery build(Kind kind, Map<String, Object> r, Samples s) {
    List<String> eq = eqFields(r, s);
    List<String> ranged = rangeFields(r);
    switch (kind) {
      case KEY:
        return keyField != null && r.containsKey(keyField)
            ? query(kind, false, cond(keyField, Op.EQ, r.get(keyField))) : null;
      case EQ:
        return eq.isEmpty() ? null : query(kind, false, eqCond(r, pick(eq)));
      case RANGE: {
        if (ranged.isEmpty()) {
          return null;
        }
        String f = pick(ranged);
        Object v = r.get(f);
        Object w = s.otherValue(f, v, random);
        Object lo = Records.compareValues(v, w) <= 0 ? v : w;
        Object hi = lo == v ? w : v;
        return query(kind, false, cond(f, Op.GTE, lo), cond(f, Op.LTE, hi));
      }
      case PREFIX: {
        List<String> strings = new ArrayList<>();
        for (String f : nonKey(r)) {
          if (r.get(f) instanceof String && !((String) r.get(f)).isEmpty()) {
            strings.add(f);
          }
        }
        if (strings.isEmpty()) {
          return null;
        }
        String f = pick(strings);
        String v = (String) r.get(f);
        return query(kind, false, cond(f, Op.PREFIX, v.substring(0, Math.min(v.length(), 1 + random.nextInt(3)))));
      }
      case AND: {
        if (eq.size() < 2) {
          return null;
        }
        List<String> two = pickDistinct(eq, 2);
        return query(kind, false, eqCond(r, two.get(0)), eqCond(r, two.get(1)));
      }
      case AND_RANGE: {
        if (eq.isEmpty() || ranged.isEmpty()) {
          return null;
        }
        String f = pick(eq);
        String g = pickOther(ranged, f);
        if (g == null) {
          return null;
        }
        return query(kind, false, eqCond(r, f), cond(g, random.nextBoolean() ? Op.GTE : Op.LTE, r.get(g)));
      }
      case OR: {
        if (eq.isEmpty()) {
          return null;
        }
        String f = pick(eq);
        Map<String, Object> other = s.records.get(random.nextInt(s.records.size()));
        List<String> otherEq = eqFields(other, s);
        String g = pickOther(otherEq, f);
        Condition second = g != null ? eqCond(other, g) : cond(f, Op.EQ, s.otherValue(f, r.get(f), random));
        return query(kind, true, eqCond(r, f), second);
      }
      case IN: {
        if (eq.isEmpty()) {
          return null;
        }
        String f = pick(eq);
        Set<Object> values = new LinkedHashSet<>();
        values.add(r.get(f));
        for (int i = 0; i < 4 && values.size() < 3; i++) {
          values.add(s.otherValue(f, r.get(f), random));
        }
        return query(kind, false, new Condition(f, Op.IN, new ArrayList<>(values)));
      }
      case TOP: {
        if (ranged.isEmpty()) {
          return null;
        }
        String sort = pick(ranged);
        String f = pickOther(eq, sort);
        List<Condition> c = f == null ? Collections.<Condition>emptyList() : Collections.singletonList(eqCond(r, f));
        return new GeneratedQuery(kind, c, false, sort, random.nextInt(4) != 0, TOP_LIMIT, null);
      }
      case GROUP: {
        List<String> groupable = new ArrayList<>();
        for (String f : eq) {
          if (s.isLowCardinality(f)) {
            groupable.add(f);
          }
        }
        if (groupable.isEmpty()) {
          return null;
        }
        String group = pick(groupable);
        String g = pickOther(ranged, group);
        String e = pickOther(eq, group);
        List<Condition> c = new ArrayList<>();
        if (g != null) {
          c.add(cond(g, random.nextBoolean() ? Op.GTE : Op.LTE, r.get(g)));
        } else if (e != null) {
          c.add(eqCond(r, e));
        }
        return new GeneratedQuery(kind, c, false, null, false, 0, group);
      }
      default:
        return null;
    }
  }

  private static GeneratedQuery query(Kind kind, boolean or, Condition... conditions) {
    return new GeneratedQuery(kind, Arrays.asList(conditions), or, null, false, 0, null);
  }

  private static Condition cond(String field, Op op, Object value) {
    return new Condition(field, op, value);
  }

  private static Condition eqCond(Map<String, Object> r, String field) {
    return new Condition(field, Op.EQ, r.get(field));
  }

  private List<String> nonKey(Map<String, Object> r) {
    List<String> fields = new ArrayList<>();
    for (String f : r.keySet()) {
      if (!f.equals(keyField)) {
        fields.add(f);
      }
    }
    return fields;
  }

  /** Fields good for equality: strings, booleans and whole numbers, low-cardinality ones first. */
  private List<String> eqFields(Map<String, Object> r, Samples s) {
    List<String> low = new ArrayList<>();
    List<String> rest = new ArrayList<>();
    for (String f : nonKey(r)) {
      Object v = r.get(f);
      if (v instanceof String || v instanceof Boolean || v instanceof Integer || v instanceof Long) {
        (s.isLowCardinality(f) ? low : rest).add(f);
      }
    }
    return low.isEmpty() ? rest : low;
  }

  /** Fields that can take a range: numbers, timestamps and dates. */
  private List<String> rangeFields(Map<String, Object> r) {
    List<String> fields = new ArrayList<>();
    for (String f : nonKey(r)) {
      Object v = r.get(f);
      if (v instanceof Number || v instanceof Instant || v instanceof LocalDate) {
        fields.add(f);
      }
    }
    return fields;
  }

  private String pick(List<String> list) {
    return list.get(random.nextInt(list.size()));
  }

  private String pickOther(List<String> list, String not) {
    List<String> rest = new ArrayList<>(list);
    rest.remove(not);
    return rest.isEmpty() ? null : pick(rest);
  }

  private List<String> pickDistinct(List<String> list, int n) {
    List<String> copy = new ArrayList<>(list);
    Collections.shuffle(copy, random);
    return copy.subList(0, n);
  }

  // ------------------------------------------------------------- samples

  /** Flattened samples and the values seen for each field. */
  private final class Samples {
    final List<Map<String, Object>> records = new ArrayList<>();
    final Map<String, List<Object>> values = new LinkedHashMap<>();

    Samples(List<Map<String, Object>> samples) {
      for (Map<String, Object> raw : samples) {
        if (raw == null) {
          continue;
        }
        Map<String, Object> flat = new LinkedHashMap<>();
        flatten("", raw, flat);
        if (!flat.isEmpty()) {
          records.add(flat);
          for (Map.Entry<String, Object> e : flat.entrySet()) {
            values.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue());
          }
        }
      }
    }

    @SuppressWarnings("unchecked")
    private void flatten(String prefix, Map<String, Object> m, Map<String, Object> out) {
      for (Map.Entry<String, Object> e : m.entrySet()) {
        String path = prefix + e.getKey();
        Object v = e.getValue();
        if (v instanceof Map) {
          flatten(path + ".", (Map<String, Object>) v, out);
        } else if (v != null && !(v instanceof Collection) && dialect.supportsValue(v)) {
          out.put(path, v);
        }
      }
    }

    /** True if the field repeats values, so equality on it matches several records. */
    boolean isLowCardinality(String field) {
      List<Object> v = values.get(field);
      if (v == null || v.size() < 4) {
        return true;
      }
      return new HashSet<>(v).size() <= Math.max(2, v.size() / 2);
    }

    /** Another value of a field of the same kind (number, string, ...), or {@code v} itself. */
    Object otherValue(String field, Object v, Random random) {
      List<Object> all = values.get(field);
      if (all == null || all.isEmpty()) {
        return v;
      }
      for (int i = 0; i < 5; i++) {
        Object w = all.get(random.nextInt(all.size()));
        boolean sameKind = (w instanceof Number && v instanceof Number) || w.getClass() == v.getClass();
        if (sameKind) {
          return w;
        }
      }
      return v;
    }
  }
}
