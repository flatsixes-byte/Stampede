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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.GZIPOutputStream;

import com.mongodb.AuthenticationMechanism;
import com.mongodb.MongoCredential;
import com.mongodb.ServerAddress;
import org.bson.BsonDocument;
import org.bson.Document;
import org.bson.RawBsonDocument;
import org.bson.codecs.DocumentCodec;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.stressframework.core.TesterRegistry;
import org.stressframework.db.ConnectionMode;
import org.stressframework.db.DatabaseConnectionInfo;
import org.stressframework.db.querygen.GeneratedQuery;
import org.stressframework.db.querygen.QueryGenerator;
import org.stressframework.db.querygen.QueryGenerator.Kind;
import org.stressframework.util.XmlUtils;

/** The MongoDB testers' parts that need no server. */
class MongoTestersOfflineTest {

  @TempDir
  Path dir;

  @Test
  void testersAreRegisteredAndAdapterSuppliesDefaults() {
    TesterRegistry.initialize();
    for (String t : new String[] {"MongoLoadTester", "MongoCRUDTester", "MongoQueryTester"}) {
      assertTrue(TesterRegistry.getTestTypes().contains(t), t);
    }
    MongoDbAdapter a = new MongoDbAdapter();
    assertEquals(ConnectionMode.SHARED, a.preferredConnectionMode());
    assertEquals("_id", a.defaultKeyField());
    assertTrue(a.reconnectsAutomatically());
  }

  // ---------------------------------------------------------- dialect

  private static List<Map<String, Object>> samples() {
    List<Map<String, Object>> list = new ArrayList<>();
    for (int i = 0; i < 30; i++) {
      Map<String, Object> r = new LinkedHashMap<>();
      r.put("_id", new ObjectId());
      r.put("status", i % 3 == 0 ? "NEW" : "SHIPPED");
      r.put("qty", i);
      r.put("customer", "Name.With(Regex)*" + i);
      r.put("ordered", Instant.ofEpochSecond(1_700_000_000L + i));
      Map<String, Object> a = new LinkedHashMap<>();
      a.put("city", i % 2 == 0 ? "Boston" : "Austin");
      r.put("address", a);
      list.add(r);
    }
    return list;
  }

  @Test
  void everyGeneratedKindRendersAsAValidMongoQuery() {
    MongoQueryDialect dialect = new MongoQueryDialect();
    QueryGenerator gen = new QueryGenerator(dialect, "_id", Kind.parse("all"), new Random(5));
    List<GeneratedQuery> queries = gen.generate(samples(), 60);
    assertEquals(Kind.values().length, queries.stream().map(GeneratedQuery::getKind).distinct().count());
    for (GeneratedQuery q : queries) {
      Map<String, Object> params = new LinkedHashMap<>();
      String text = dialect.render(q, params);
      MongoQuery parsed = MongoQuery.parse(text);
      if (q.getKind() == Kind.GROUP) {
        assertEquals(MongoQuery.Kind.AGGREGATE, parsed.getKind(), text);
        assertNotNull(parsed.bindPipeline(params));
      } else {
        Document find = parsed.bindFind(params);
        assertNotNull(find.get("filter"), text);
        if (q.getKind() == Kind.TOP) {
          assertEquals(QueryGenerator.TOP_LIMIT, find.get("limit"), text);
        }
      }
    }
  }

  @Test
  void renderingDetails() {
    MongoQueryDialect d = new MongoQueryDialect();
    ObjectId id = new ObjectId();
    GeneratedQuery key = new QueryGenerator(d, "_id", Kind.parse("key"), new Random(1))
        .generateFor(Map.of("_id", id, "x", 1), List.of());
    Map<String, Object> p = new LinkedHashMap<>();
    String text = d.render(key, p);
    assertTrue(text.contains("$oid") && p.isEmpty(), "ObjectIds are written inline: " + text);

    QueryGenerator rangeGen = new QueryGenerator(d, "_id", Kind.parse("range"), new Random(1));
    Map<String, Object> rec = new LinkedHashMap<>();
    rec.put("qty", 5);
    GeneratedQuery range = rangeGen.generateFor(rec, List.of(Map.of("qty", 9)));
    p.clear();
    Document filter = MongoQuery.parse(d.render(range, p)).bindFind(p).get("filter", Document.class);
    assertEquals(2, filter.get("qty", Document.class).size(), "both bounds merged on one field: " + filter.toJson());

    assertEquals("a\\.b\\(c\\)\\*", MongoQueryDialect.escapeRegex("a.b(c)*"));
  }

  // ---------------------------------------------------------- explain

  @Test
  void explainSummaryFindsStagesAndCounts() {
    Document indexed = Document.parse("{\"queryPlanner\": {\"winningPlan\": {\"stage\": \"FETCH\", \"inputStage\":"
        + " {\"stage\": \"IXSCAN\", \"indexName\": \"status_1\"}}, \"rejectedPlans\": [{\"stage\": \"COLLSCAN\"}]},"
        + " \"executionStats\": {\"nReturned\": 12, \"totalKeysExamined\": 12, \"totalDocsExamined\": 12,"
        + " \"executionTimeMillis\": 3}}");
    MongoExplain e = MongoExplain.summarize(indexed);
    assertEquals(List.of("FETCH", "IXSCAN"), e.stages);
    assertFalse(e.isCollectionScan(), "rejected plans are ignored");
    assertEquals(12, e.returned);
    assertTrue(e.toString().contains("keys examined 12"));

    Document agg = Document.parse("{\"stages\": [{\"$cursor\": {\"queryPlanner\": {\"winningPlan\":"
        + " {\"stage\": \"COLLSCAN\"}}, \"executionStats\": {\"nReturned\": 500, \"totalDocsExamined\": 500}}},"
        + " {\"$group\": {}}]}");
    MongoExplain a = MongoExplain.summarize(agg);
    assertTrue(a.isCollectionScan());
    assertEquals(500, a.docsExamined);
  }

  // ---------------------------------------------------------- options

  @Test
  void queryOptionsComeFromAttributesThenDefaults() throws Exception {
    org.w3c.dom.Element e = XmlUtils.parse(new ByteArrayInputStream(
        ("<query type='distinct' field='address.city' max-time-ms='250' read-preference='secondaryPreferred'"
            + " explain='true'/>").getBytes(StandardCharsets.UTF_8))).getDocumentElement();
    MongoQueryRunner.Options defaults = new MongoQueryRunner.Options("auto", null, 1000, 50, null, "c", null,
        false, true);
    MongoQueryRunner.Options o = MongoQueryRunner.Options.from(e, defaults);
    assertEquals("distinct", o.type);
    assertEquals("address.city", o.field);
    assertEquals(250, o.maxTimeMs);
    assertEquals(50, o.batchSize);
    assertEquals("secondaryPreferred", o.readPreference.getName());
    assertTrue(o.explain && o.requireIndex);
    org.w3c.dom.Element bad = XmlUtils.parse(new ByteArrayInputStream(
        "<query type='distinct'/>".getBytes(StandardCharsets.UTF_8))).getDocumentElement();
    assertThrows(IllegalArgumentException.class, () -> MongoQueryRunner.Options.from(bad, defaults));
  }

  @Test
  void incrementUpdatesUseTheDifference() {
    Map<String, Object> before = new LinkedHashMap<>();
    before.put("qty", 10);
    before.put("total", 100L);
    before.put("status", "NEW");
    Map<String, Object> changes = new LinkedHashMap<>();
    changes.put("qty", 13);
    changes.put("total", 90L);
    changes.put("status", "PAID");
    Bson inc = MongoCRUDTester.updates(changes, before, true);
    BsonDocument d = inc.toBsonDocument(Document.class, com.mongodb.MongoClientSettings.getDefaultCodecRegistry());
    assertEquals(3, d.getDocument("$inc").getInt32("qty").getValue());
    assertEquals(-10, d.getDocument("$inc").getInt64("total").getValue());
    assertEquals("PAID", d.getDocument("$set").getString("status").getValue());
    BsonDocument set = MongoCRUDTester.updates(changes, before, false)
        .toBsonDocument(Document.class, com.mongodb.MongoClientSettings.getDefaultCodecRegistry());
    assertFalse(set.containsKey("$inc"));
  }

  // ---------------------------------------------------------- connection

  @Test
  void credentialsForEachMechanism() {
    MongoCredential scram = MongoDbAdapter.credential(DatabaseConnectionInfo.builder().username("u").password("p")
        .option("auth-mechanism", "scram-sha-256").build());
    assertEquals(AuthenticationMechanism.SCRAM_SHA_256, scram.getAuthenticationMechanism());
    assertEquals("admin", scram.getSource());
    MongoCredential fromUri = MongoDbAdapter.credential(DatabaseConnectionInfo.builder()
        .uri("mongodb://x:y@h/db?authSource=users").username("u").password("p").build());
    assertEquals("users", fromUri.getSource(), "authSource from the URI is kept");
    MongoCredential x509 = MongoDbAdapter.credential(DatabaseConnectionInfo.builder()
        .option("auth-mechanism", "MONGODB-X509").build());
    assertEquals(AuthenticationMechanism.MONGODB_X509, x509.getAuthenticationMechanism());
    MongoCredential plain = MongoDbAdapter.credential(DatabaseConnectionInfo.builder().username("u").password("p")
        .option("auth-mechanism", "PLAIN").build());
    assertEquals("$external", plain.getSource());
    assertNull(MongoDbAdapter.credential(DatabaseConnectionInfo.builder().build()));
  }

  @Test
  void atlasIsRecognisedAndFailuresExplained() {
    DatabaseConnectionInfo atlas = DatabaseConnectionInfo.builder().uri("mongodb+srv://cluster0.abcde.mongodb.net").build();
    DatabaseConnectionInfo local = DatabaseConnectionInfo.builder().uri("mongodb://localhost:27017").build();
    assertTrue(MongoDbAdapter.isAtlas(atlas));
    assertTrue(MongoDbAdapter.isAtlas(DatabaseConnectionInfo.builder()
        .set("hosts", "cluster0-shard-00-00.abcde.mongodb.net:27017").build()));
    assertFalse(MongoDbAdapter.isAtlas(local));
    assertTrue(MongoDbAdapter.connectionHint(atlas, org.stressframework.db.ErrorCategory.TIMEOUT).contains("Network Access"));
    assertTrue(MongoDbAdapter.connectionHint(atlas, org.stressframework.db.ErrorCategory.AUTHENTICATION).contains("Database Access"));
    assertTrue(MongoDbAdapter.connectionHint(local, org.stressframework.db.ErrorCategory.CONNECTION).contains("mongod"));
    assertEquals("", MongoDbAdapter.connectionHint(local, org.stressframework.db.ErrorCategory.OTHER));
  }

  @Test
  void unsetEnvironmentVariablesAreReportedByName() {
    Exception e = assertThrows(IllegalArgumentException.class, () -> MongoDbAdapter.settings(
        DatabaseConnectionInfo.builder().uri("mongodb+srv://x.mongodb.net").username("u")
            .password("${STAMPEDE_SURELY_UNSET_VAR}").build()));
    assertTrue(e.getMessage().contains("STAMPEDE_SURELY_UNSET_VAR"), e.getMessage());
  }

  @Test
  void hostFormsIncludingIpv6() {
    assertEquals(new ServerAddress("db1", 27018), MongoDbAdapter.serverAddress("db1:27018"));
    assertEquals(new ServerAddress("db1", 27017), MongoDbAdapter.serverAddress("db1"));
    assertEquals(new ServerAddress("::1", 27019), MongoDbAdapter.serverAddress("[::1]:27019"));
    assertEquals(new ServerAddress("::1", 27017), MongoDbAdapter.serverAddress("[::1]"));
  }

  @Test
  void discoveryPoolAndTlsOptions() throws Exception {
    DatabaseConnectionInfo info = DatabaseConnectionInfo.builder().set("host", "db1")
        .option("direct-connection", "true").option("replica-set", "rs0")
        .option("max-connecting", "8").option("max-idle-ms", "60000").option("compressors", "zlib").build();
    com.mongodb.MongoClientSettings s = MongoDbAdapter.settings(info);
    assertEquals(com.mongodb.connection.ClusterConnectionMode.SINGLE, s.getClusterSettings().getMode());
    assertEquals("rs0", s.getClusterSettings().getRequiredReplicaSetName());
    assertEquals(8, s.getConnectionPoolSettings().getMaxConnecting());
    assertEquals(1, s.getCompressorList().size());
    assertThrows(IllegalArgumentException.class, () -> MongoDbAdapter.settings(DatabaseConnectionInfo.builder()
        .option("compressors", "zstd").build()));
    assertThrows(IllegalArgumentException.class, () -> MongoDbAdapter.sslContext(
        Files.write(dir.resolve("empty.pem"), new byte[0]).toString(), null, ""));
  }

  // ---------------------------------------------------------- files

  private static byte[] bson(Document... docs) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    for (Document d : docs) {
      RawBsonDocument raw = new RawBsonDocument(d, new DocumentCodec());
      byte[] b = new byte[raw.getByteBuffer().remaining()];
      raw.getByteBuffer().get(b);
      out.write(b);
    }
    return out.toByteArray();
  }

  private static byte[] gzip(byte[] data) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (OutputStream gz = new GZIPOutputStream(out)) {
      gz.write(data);
    }
    return out.toByteArray();
  }

  @Test
  void directorySourceReadsEveryFormatOnce() throws Exception {
    Path data = Files.createDirectories(dir.resolve("data"));
    Files.write(data.resolve("a-array.json"),
        "[ {\"_id\": 1, \"n\": \"a\"}, {\"_id\": 2, \"when\": {\"$date\": \"2026-01-02T00:00:00Z\"}} ]".getBytes(StandardCharsets.UTF_8));
    Files.write(data.resolve("b-lines.json"), "{\"_id\": 3}\n\n{\"_id\": 4}\n".getBytes(StandardCharsets.UTF_8));
    Files.write(data.resolve("c-pretty.json"), "{\n  \"_id\": 5,\n  \"nested\": {\"x\": 1}\n}\n".getBytes(StandardCharsets.UTF_8));
    Files.write(data.resolve("d.ndjson.gz"), gzip("{\"_id\": 6}\n{\"_id\": 7}".getBytes(StandardCharsets.UTF_8)));
    Files.write(data.resolve("e.bson"), bson(new Document("_id", 8), new Document("_id", 9).append("oid", new ObjectId())));
    Files.write(data.resolve("f.bson.gz"), gzip(bson(new Document("_id", 10))));
    Files.write(data.resolve("e.metadata.json"), "{\"indexes\": []}".getBytes(StandardCharsets.UTF_8));
    Files.write(data.resolve("notes.txt"), "ignored".getBytes(StandardCharsets.UTF_8));

    MongoDocumentSource source = new MongoDocumentSource(data, null, false);
    assertEquals(6, source.getFileCount());
    List<Object> ids = new ArrayList<>();
    List<Document> batch;
    while (!(batch = source.next(3)).isEmpty()) {
      assertTrue(batch.size() <= 3);
      for (Document d : batch) {
        ids.add(((Number) d.get("_id")).intValue());
      }
    }
    assertEquals(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10), ids);
    assertEquals(6, source.getFilesDone());
    assertEquals(10, source.getDocuments());

    MongoDocumentSource pattern = new MongoDocumentSource(data, "*.bson*", false);
    assertEquals(2, pattern.getFileCount());
    assertThrows(IllegalArgumentException.class, () -> new MongoDocumentSource(data, "*.csv", false));
    assertThrows(IllegalArgumentException.class, () -> new MongoDocumentSource(dir.resolve("missing"), null, false));
  }

  @Test
  void sampleDataAndSampleQueriesAreValid() throws Exception {
    MongoDocumentSource source = new MongoDocumentSource(Path.of("config/samples/mongodb/data"), null, false);
    assertEquals(3, source.getFileCount());
    long n = 0;
    List<Document> batch;
    while (!(batch = source.next(100)).isEmpty()) {
      n += batch.size();
    }
    assertEquals(800, n);

    int queries = 0;
    try (java.util.stream.Stream<Path> files = Files.list(Path.of("config/samples/mongodb"))) {
      for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".xml"))::iterator) {
        for (org.w3c.dom.Element q : XmlUtils.childElements(
            XmlUtils.parse(f.toFile()).getDocumentElement(), "queries")) {
          for (org.w3c.dom.Element query : XmlUtils.childElements(q, "query")) {
            MongoQueryRunner.Options.from(query, MongoQueryRunner.Options.DEFAULT);
            assertNotNull(MongoQuery.parse(XmlUtils.childText(query, "text")), f + " " + query.getAttribute("name"));
            queries++;
          }
        }
      }
    }
    assertEquals(10, queries);
  }

  @Test
  void badFilesNameTheFile() throws Exception {
    Path data = Files.createDirectories(dir.resolve("bad"));
    Files.write(data.resolve("x.jsonl"), "{\"_id\": 1}\n{not json\n".getBytes(StandardCharsets.UTF_8));
    MongoDocumentSource source = new MongoDocumentSource(data, null, false);
    Exception e = assertThrows(java.io.IOException.class, () -> source.next(10));
    assertTrue(e.getMessage().contains("x.jsonl"), e.getMessage());
  }

  @Test
  void choiceParametersAreChecked() throws Exception {
    String file = org.stressframework.TestFiles.write(dir, "t.xml",
        "<stresstest><testtype>MongoCRUDTester</testtype><parameters>"
            + "<param name='update-style'>Find-And-Modify</param><param name='delete-style'>nope</param>"
            + "</parameters></stresstest>");
    org.stressframework.core.TestData data = new org.stressframework.core.TestData(file);
    assertEquals("find-and-modify", MongoTestSupport.choice(data, "update-style", "set", "find-and-modify"));
    assertEquals("insert", MongoTestSupport.choice(data, "create-style", "insert", "upsert"));
    assertThrows(IllegalArgumentException.class, () -> MongoTestSupport.choice(data, "delete-style", "delete"));
  }

  @Test
  void loadedDocumentsConvertToRecords() {
    Document d = Document.parse("{\"_id\": {\"$oid\": \"65a1b2c3d4e5f60718293a4b\"}, \"when\": {\"$date\": \"2026-01-02T00:00:00Z\"}}");
    Map<String, Object> r = MongoValues.toRecord(d);
    assertInstanceOf(ObjectId.class, r.get("_id"));
    assertEquals(Instant.parse("2026-01-02T00:00:00Z"), r.get("when"));
  }
}
