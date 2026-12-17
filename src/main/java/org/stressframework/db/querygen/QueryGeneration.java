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

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

import org.stressframework.db.DatabaseAdapter;
import org.stressframework.db.Target;
import org.stressframework.util.XmlUtils;

/**
 * Query generation for one tester: generates queries with
 * {@link QueryGenerator}, renders them with the adapter's
 * {@link QueryDialect}, checks them against the database and writes them
 * as a {@code <queries>} file that {@code QueryTester} can run.
 */
public final class QueryGeneration {

  private final QueryGenerationConfig config;
  private final QueryDialect dialect;
  private final QueryGenerator generator;

  public QueryGeneration(QueryGenerationConfig config, QueryDialect dialect, String keyField) {
    this.config = config;
    this.dialect = dialect;
    this.generator = new QueryGenerator(dialect, keyField, config.getKinds(), config.newRandom());
    if (generator.getKinds().isEmpty()) {
      throw new IllegalArgumentException("none of the query kinds " + config.getKinds()
          + " can be expressed by this adapter's query language");
    }
  }

  /** Query generation for an adapter; fails if the adapter has no query dialect. */
  public static QueryGeneration forAdapter(QueryGenerationConfig config, DatabaseAdapter adapter, Target target) {
    QueryDialect dialect = adapter.queryDialect();
    if (dialect == null) {
      throw new IllegalArgumentException("the " + adapter.getName() + " adapter cannot generate queries"
          + " (it has no query dialect)");
    }
    return new QueryGeneration(config, dialect, target == null ? null : target.getKeyField());
  }

  public QueryGenerationConfig getConfig() {
    return config;
  }

  public QueryGenerator getGenerator() {
    return generator;
  }

  /** Renders one query under the given name. */
  public RenderedQuery render(String name, GeneratedQuery q) {
    Map<String, Object> params = new LinkedHashMap<>();
    String text = dialect.render(q, params);
    return new RenderedQuery(name, q, text, params, -1);
  }

  /** A name for the i-th generated query, e.g. {@code gen-03-and-status-city}. */
  public static String nameFor(int i, GeneratedQuery q) {
    StringBuilder sb = new StringBuilder(String.format("gen-%02d-%s", i, q.getKind().label()));
    List<String> fields = new ArrayList<>();
    for (GeneratedQuery.Condition c : q.getConditions()) {
      if (!fields.contains(c.getField())) {
        fields.add(c.getField());
      }
    }
    if (q.getGroupBy() != null) {
      fields.add("by-" + q.getGroupBy());
    }
    if (q.getSortField() != null) {
      fields.add("by-" + q.getSortField());
    }
    for (String f : fields) {
      sb.append('-').append(f.replaceAll("[^A-Za-z0-9]+", "_"));
    }
    return sb.toString();
  }

  /**
   * Generates queries from {@code samples}, runs each once and keeps those
   * that return at least one result.
   */
  public List<RenderedQuery> generateChecked(List<Map<String, Object>> samples, DatabaseAdapter adapter,
      Target target, Consumer<String> log) {
    List<RenderedQuery> kept = new ArrayList<>();
    int i = 0;
    for (GeneratedQuery q : generator.generate(samples, config.getCount())) {
      RenderedQuery r;
      try {
        r = render(nameFor(++i, q), q);
      } catch (RuntimeException e) {
        log.accept("generated query cannot be written in this query language, dropped: " + q.describe() + " (" + e.getMessage() + ")");
        continue;
      }
      try {
        long n = adapter.query(target, r.getText(), r.getParams());
        if (n >= r.getMinResults()) {
          kept.add(r.withResults(n));
        } else {
          log.accept("generated query " + r.getName() + " returned no results, dropped: " + q.describe());
        }
      } catch (Exception e) {
        log.accept("generated query " + r.getName() + " failed, dropped: " + e + " (" + r.getText() + ")");
      }
    }
    return kept;
  }

  /**
   * Generates and checks queries, logs each one and writes them to the
   * configured output file, if any.
   *
   * @param population how many records the samples were drawn from (for the log), or -1
   * @param source     what the queries were generated from (for the file's comment)
   */
  public List<RenderedQuery> generateLogAndSave(List<Map<String, Object>> samples, long population,
      DatabaseAdapter adapter, Target target, String source, Consumer<String> log) throws IOException {
    List<RenderedQuery> queries = generateChecked(samples, adapter, target, log);
    log.accept("generated " + queries.size() + " queries from a sample of " + samples.size()
        + (population >= 0 ? " of " + population : "") + " records:");
    for (RenderedQuery r : queries) {
      log.accept(String.format("  %-40s %-7s %6d results  %s", r.getName(),
          r.getQuery().isComplex() ? "complex" : "simple", r.getResults(), r.getText()));
    }
    if (config.getOutput() != null) {
      write(queries, config.getOutput(), source);
      log.accept("wrote " + queries.size() + " generated queries to " + config.getOutput());
    }
    return queries;
  }

  /** Writes queries as a {@code <queries>} file for {@code QueryTester}. */
  public static void write(List<RenderedQuery> queries, String path, String source) throws IOException {
    Document doc = XmlUtils.newDocumentBuilder().newDocument();
    Element root = doc.createElement("queries");
    doc.appendChild(root);
    root.appendChild(doc.createComment(" Generated by Stampede from " + source + " at " + Instant.now()
        + ". Each query was built from a real record and returned results when checked. "));
    for (RenderedQuery r : queries) {
      root.appendChild(doc.createComment(" " + (r.getQuery().isComplex() ? "complex" : "simple") + ": "
          + safeComment(r.getQuery().describe())
          + (r.getResults() >= 0 ? " (" + r.getResults() + " results when generated)" : "") + " "));
      Element q = doc.createElement("query");
      q.setAttribute("name", r.getName());
      q.setAttribute("weight", "1");
      q.setAttribute("min-results", Long.toString(r.getMinResults()));
      if (r.getMaxResults() != Long.MAX_VALUE) {
        q.setAttribute("max-results", Long.toString(r.getMaxResults()));
      }
      Element text = doc.createElement("text");
      text.setTextContent(r.getText());
      q.appendChild(text);
      for (Map.Entry<String, Object> p : r.getParams().entrySet()) {
        Element param = doc.createElement("param");
        param.setAttribute("name", p.getKey());
        param.setAttribute("type", GeneratedQuery.typeOf(p.getValue()));
        param.setTextContent(GeneratedQuery.format(p.getValue()));
        q.appendChild(param);
      }
      root.appendChild(q);
    }
    File out = new File(path);
    File dir = out.getAbsoluteFile().getParentFile();
    if (dir != null) {
      Files.createDirectories(dir.toPath());
    }
    File tmp = new File(dir, out.getName() + ".tmp");
    try {
      Transformer t = TransformerFactory.newInstance().newTransformer();
      t.setOutputProperty(OutputKeys.INDENT, "yes");
      t.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
      t.transform(new DOMSource(doc), new StreamResult(tmp));
    } catch (TransformerException e) {
      throw new IOException("cannot write " + path + ": " + e.getMessage(), e);
    }
    Files.move(tmp.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
  }

  private static String safeComment(String s) {
    return s.replace("--", "- -");
  }
}
