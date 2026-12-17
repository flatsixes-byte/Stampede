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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.stressframework.TestFiles;
import org.stressframework.core.StressTester;
import org.stressframework.core.TestData;
import org.stressframework.core.TesterRegistry;
import org.stressframework.db.memory.InMemoryAdapter;
import org.stressframework.db.memory.InMemoryQueryDialect;
import org.stressframework.db.querygen.GeneratedQuery;
import org.stressframework.db.querygen.QueryDialect;
import org.stressframework.db.querygen.QueryGenerator;
import org.stressframework.db.querygen.QueryGenerator.Kind;
import org.stressframework.db.querygen.QuerySampler;
import org.stressframework.results.ResponseTimeStats;

/** Query generation in the generic testers, against the in-memory adapter. */
class QueryGenerationTest {

  @TempDir
  Path dir;

  private static final String RECORD =
      "<record>"
          + "<field name='id' type='long' key='true'>${SEQ}</field>"
          + "<field name='status'>${__STATUS__}</field>"
          + "<field name='qty' type='int' update='true'>${NN}</field>"
          + "<field name='address.city' update='true'>${__CITY__}</field>"
          + "<field name='created' type='timestamp'>${NOW}</field>"
          + "</record>";

  private String fields;

  @BeforeEach
  void reset() throws Exception {
    Sequences.reset();
    InMemoryAdapter.dropAll();
    DatabaseStats.reset();
    QuerySampler.resetAll();
    ResponseTimeStats.global().reset();
    fields = TestFiles.write(dir, "fields.xml",
        "<fields>"
            + "<field><class>WordListField</class><token>__STATUS__</token>"
            + "<words><word>NEW</word><word>PAID</word><word>SHIPPED</word></words></field>"
            + "<field><class>WordListField</class><token>__CITY__</token>"
            + "<words><word>Boston</word><word>Austin</word><word>Denver</word><word>Reno</word></words></field>"
            + "</fields>");
  }

  private String testFile(String name, String testType, String body) throws Exception {
    return testFile(name, testType, "", body);
  }

  private String testFile(String name, String testType, String params, String body) throws Exception {
    return TestFiles.write(dir, name,
        "<stresstest><testtype>" + testType + "</testtype><toscreen>false</toscreen>"
            + "<adapter>memory</adapter><connection><database>gen</database></connection>"
            + "<target>orders</target>"
            + "<parameters><param name='field-config'>" + fields + "</param>" + params + "</parameters>"
            + body + "</stresstest>");
  }

  private static StressTester run(String file) throws Exception {
    StressTester tester = TesterRegistry.newTester(new TestData(file).getTestType());
    tester.initialize(tester.getTestDataInstance(file), "1");
    tester.runTest();
    return tester;
  }

  private static ResponseTimeStats.Summary stats(String op) {
    ResponseTimeStats.Summary s = ResponseTimeStats.global().summary(op);
    assertNotNull(s, "no stats for " + op + "; have " + ResponseTimeStats.global().summaries().keySet());
    return s;
  }

  private static List<Map<String, Object>> samples(int n) {
    List<Map<String, Object>> list = new ArrayList<>();
    String[] status = {"NEW", "PAID", "SHIPPED"};
    for (int i = 0; i < n; i++) {
      Map<String, Object> r = new LinkedHashMap<>();
      r.put("id", (long) i);
      r.put("status", status[i % 3]);
      r.put("qty", i * 7 % 100);
      r.put("name", "customer-" + i);
      r.put("created", Instant.ofEpochSecond(1_700_000_000L + i * 3600L));
      Map<String, Object> address = new LinkedHashMap<>();
      address.put("city", i % 2 == 0 ? "Boston" : "Austin");
      r.put("address", address);
      list.add(r);
    }
    return list;
  }

  /** A dialect that supports everything and renders the description, for testing the generator alone. */
  private static final QueryDialect EVERYTHING = new QueryDialect() {
    @Override
    public boolean supports(Feature feature) {
      return true;
    }

    @Override
    public String render(GeneratedQuery query, Map<String, Object> params) {
      return query.describe();
    }
  };

  @Test
  void everyKindIsGeneratedAndMatchesItsSourceRecord() {
    List<Map<String, Object>> data = samples(40);
    QueryGenerator gen = new QueryGenerator(EVERYTHING, "id", EnumSet.allOf(Kind.class), new Random(1));
    List<GeneratedQuery> queries = gen.generate(data, 40);
    Set<Kind> seen = EnumSet.noneOf(Kind.class);
    for (GeneratedQuery q : queries) {
      seen.add(q.getKind());
    }
    assertEquals(EnumSet.allOf(Kind.class), seen, "kinds generated: " + seen);
    assertTrue(queries.stream().anyMatch(q -> q.getConditions().stream().anyMatch(c -> c.getField().equals("address.city"))),
        "nested fields are used by dotted path");
  }

  @Test
  void kindsCanBeChosenAndUnsupportedOnesAreDropped() {
    assertEquals(EnumSet.of(Kind.KEY, Kind.EQ, Kind.RANGE, Kind.PREFIX), Kind.parse("simple"));
    assertEquals(EnumSet.of(Kind.OR, Kind.TOP), Kind.parse("or, top"));
    assertThrows(IllegalArgumentException.class, () -> Kind.parse("fuzzy"));
    QueryGenerator gen = new QueryGenerator(new InMemoryQueryDialect(), "id", Kind.parse("all"), new Random(2));
    assertEquals(List.of(Kind.KEY, Kind.EQ, Kind.RANGE, Kind.AND, Kind.AND_RANGE), gen.getKinds());
  }

  @Test
  void generateForBuildsAQueryMatchingThatRecord() throws Exception {
    InMemoryAdapter a = new InMemoryAdapter();
    a.open(DatabaseConnectionInfo.builder().database("one").build());
    Target t = new Target("orders", "id");
    List<Map<String, Object>> data = samples(10);
    for (Map<String, Object> r : data) {
      a.insert(t, r);
    }
    QueryGenerator gen = new QueryGenerator(a.queryDialect(), "id", Kind.parse("all"), new Random(3));
    for (int i = 0; i < 50; i++) {
      Map<String, Object> record = data.get(i % data.size());
      GeneratedQuery q = gen.generateFor(record, data);
      Map<String, Object> params = new LinkedHashMap<>();
      String text = a.queryDialect().render(q, params);
      assertTrue(a.query(t, text, params) >= 1, q + " -> " + text + " " + params);
    }
  }

  @Test
  void loaderWritesQueriesThatQueryTesterRuns() throws Exception {
    Path out = dir.resolve("out/generated.xml");
    LoadTester load = (LoadTester) run(testFile("load.xml", "LoadTester",
        "<iterations>10</iterations><batchsize>30</batchsize>" + RECORD
            + "<query-generation><count>12</count><sample-size>100</sample-size><seed>7</seed>"
            + "<output>" + out + "</output></query-generation>"));
    assertEquals(300, load.getRecordsLoaded());
    assertTrue(Files.isRegularFile(out));
    String xml = new String(Files.readAllBytes(out), "UTF-8");
    assertTrue(xml.contains("<queries>") && xml.contains("min-results=\"1\""), xml);

    run(testFile("query.xml", "QueryTester",
        "<iterations>200</iterations><queries file='" + out + "'/>"));
    long count = 0;
    for (Map.Entry<String, ResponseTimeStats.Summary> e : ResponseTimeStats.global().summaries().entrySet()) {
      if (e.getKey().startsWith("QueryTester.gen-")) {
        assertEquals(0, e.getValue().failures, e.getKey());
        count += e.getValue().count;
      }
    }
    assertEquals(200, count);
    assertEquals("errors: none", DatabaseStats.summary());
  }

  @Test
  void queryTesterCanGenerateItsOwnQueriesFromExistingData() throws Exception {
    run(testFile("load.xml", "LoadTester", "<iterations>5</iterations><batchsize>40</batchsize>" + RECORD));
    Path out = dir.resolve("from-query-tester.xml");
    run(testFile("query.xml", "QueryTester",
        "<iterations>100</iterations>"
            + "<query-generation><kinds>complex</kinds><count>6</count><output>" + out + "</output></query-generation>"));
    assertTrue(Files.isRegularFile(out));
    assertTrue(ResponseTimeStats.global().summaries().keySet().stream()
        .anyMatch(k -> k.startsWith("QueryTester.gen-") && (k.contains("-and-") || k.contains("-and_range-"))),
        ResponseTimeStats.global().summaries().keySet().toString());
    assertEquals("errors: none", DatabaseStats.summary());
  }

  @Test
  void crudLifecycleChecksAGeneratedQueryFindsEachRecord() throws Exception {
    run(testFile("crud.xml", "CRUDTester",
        "<iterations>60</iterations>" + RECORD + "<query-generation/>"));
    long queries = 0;
    for (Map.Entry<String, ResponseTimeStats.Summary> e : ResponseTimeStats.global().summaries().entrySet()) {
      if (e.getKey().startsWith("CRUDTester.query-")) {
        assertEquals(0, e.getValue().failures, e.getKey());
        queries += e.getValue().count;
      }
    }
    assertEquals(60, queries);
    assertEquals(0, stats("CRUDTester").failures);
  }

  @Test
  void crudMixIncludesWeightedGeneratedQueries() throws Exception {
    run(testFile("mix.xml", "CRUDTester",
        "<param name='mode'>mix</param><param name='initial-records'>30</param><param name='delete-weight'>5</param>",
        "<iterations>300</iterations>" + RECORD + "<query-generation><weight>40</weight></query-generation>"));
    long queries = 0;
    for (Map.Entry<String, ResponseTimeStats.Summary> e : ResponseTimeStats.global().summaries().entrySet()) {
      if (e.getKey().startsWith("CRUDTester.query-")) {
        assertEquals(0, e.getValue().failures, e.getKey());
        queries += e.getValue().count;
      }
    }
    assertTrue(queries > 50, "queries run: " + queries);
    assertEquals(0, stats("CRUDTester").failures);
  }

  @Test
  void disabledGenerationIsIgnored() throws Exception {
    run(testFile("crud.xml", "CRUDTester",
        "<iterations>5</iterations>" + RECORD + "<query-generation enabled='false'/>"));
    assertFalse(ResponseTimeStats.global().summaries().keySet().stream().anyMatch(k -> k.contains(".query-")));
  }
}
