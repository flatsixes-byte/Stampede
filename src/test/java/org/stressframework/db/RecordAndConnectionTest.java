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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.stressframework.TestFiles;
import org.stressframework.connection.ConnectionInfo;
import org.stressframework.datagen.TextTemplateParser;
import org.stressframework.db.memory.InMemoryAdapter;
import org.stressframework.util.XmlUtils;

class RecordAndConnectionTest {

  @TempDir
  Path dir;

  @BeforeEach
  void reset() {
    Sequences.reset();
    InMemoryAdapter.dropAll();
  }

  @Test
  void fieldTypesConvertGeneratedText() {
    assertEquals(42, FieldType.INT.convert(" 42 "));
    assertEquals(42L, FieldType.LONG.convert("42"));
    assertEquals(new BigDecimal("1.50"), FieldType.DECIMAL.convert("1.50"));
    assertEquals(Boolean.TRUE, FieldType.BOOLEAN.convert("Y"));
    assertEquals(Instant.parse("2026-01-02T03:04:05.678Z"), FieldType.TIMESTAMP.convert("2026-01-02T03:04:05.678"));
    assertEquals(Instant.ofEpochMilli(1000), FieldType.TIMESTAMP.convert("1000"));
    assertEquals(LocalDate.of(2026, 1, 2), FieldType.DATE.convert("2026-01-02T10:00:00"));
    assertNotNull(FieldType.UUID.convert(UUID.randomUUID().toString()));
    assertEquals(7L, FieldType.AUTO.convert("7"));
    assertEquals("", FieldType.STRING.convert(""));
    assertEquals(null, FieldType.INT.convert(""));
    assertThrows(IllegalArgumentException.class, () -> FieldType.INT.convert("abc"));
    assertThrows(IllegalArgumentException.class, () -> FieldType.parse("blob"));
  }

  @Test
  void generatorBuildsTypedNestedRecordsWithBuiltInsAndConsistentNames() throws Exception {
    String fields = TestFiles.write(dir, "fields.xml",
        "<config><custom-fields>"
            + "<custom-field><class>NameField</class><token>__NAME__</token></custom-field>"
            + "<custom-field><class>EmailField</class><token>__EMAIL__</token></custom-field>"
            + "</custom-fields></config>");
    String test = TestFiles.write(dir, "t.xml",
        "<stresstest><record>"
            + "<field name='_id' type='long' key='true'>${SEQ}</field>"
            + "<field name='name'>${__NAME__}</field>"
            + "<field name='contact.email' update='true'>${__EMAIL__}</field>"
            + "<field name='thread'>${THREAD}-${ITERATION}</field>"
            + "<field name='qty' type='int' update='true'>${N}</field>"
            + "</record></stresstest>");
    RecordSpec spec = RecordSpec.fromTestData(new org.stressframework.core.TestData(test));
    assertEquals("_id", spec.getKeyFieldName());
    assertEquals(Arrays.asList("contact.email", "qty"),
        Arrays.asList(spec.getUpdatableFields().get(0).getName(), spec.getUpdatableFields().get(1).getName()));

    TextTemplateParser parser = new TextTemplateParser();
    parser.loadFieldConfig(fields);
    RecordGenerator a = new RecordGenerator(spec, parser, "t1");
    RecordGenerator b = new RecordGenerator(spec, new TextTemplateParser(), "t2");

    Map<String, Object> r1 = a.generate(5);
    assertEquals(1L, r1.get("_id"));
    assertEquals(2L, b.generate(0).get("_id"), "sequence is shared across generators");
    assertEquals("t1-5", r1.get("thread"));
    assertTrue(r1.get("qty") instanceof Integer);
    String name = (String) r1.get("name");
    String email = (String) Records.getPath(r1, "contact.email");
    assertTrue(email.startsWith(name.toLowerCase().replace(' ', '.')), name + " / " + email);

    Map<String, Object> changes = a.generateChanges(6);
    assertEquals(new HashSet<>(Arrays.asList("contact.email", "qty")), changes.keySet());
  }

  @Test
  void verifyReportsDifferencesAndIgnoresExtraFields() {
    RecordSpec spec = new RecordSpec(Arrays.asList(
        new FieldSpec("id", FieldType.LONG, "", true, false),
        new FieldSpec("qty", FieldType.INT, "", false, true)));
    Map<String, Object> expected = new LinkedHashMap<>();
    expected.put("id", 1L);
    expected.put("qty", 5);
    Map<String, Object> actual = new LinkedHashMap<>(expected);
    actual.put("qty", 5L);          // a database may return a different numeric type
    actual.put("_version", 3);      // and add its own fields
    assertTrue(spec.verify(expected, actual).isEmpty());
    actual.put("qty", 6);
    List<String> diffs = spec.verify(expected, actual);
    assertEquals(1, diffs.size());
    assertTrue(diffs.get(0).startsWith("qty"));
    assertEquals(Arrays.asList("record not found"), spec.verify(expected, null));
  }

  @Test
  void connectionInfoCombinesConnectInfoAndTestOverrides() throws Exception {
    Map<String, String> props = new LinkedHashMap<>();
    props.put("tls", "true");
    props.put("maxPoolSize", "20");
    ConnectionInfo server = new ConnectionInfo("db1", 27017, "app", "s3cret", "shop", ConnectionInfo.NO_LAG, props);
    String xml = "<connection><database>shop_test</database><port>27018</port><timeout>5000</timeout>"
        + "<options><option name='readPreference'>secondary</option></options></connection>";
    DatabaseConnectionInfo info = DatabaseConnectionInfo.builder(server)
        .applyOverrides(XmlUtils.parse(new java.io.ByteArrayInputStream(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8))).getDocumentElement())
        .build();
    assertEquals(Arrays.asList("db1:27018"), info.getHosts());
    assertEquals("shop_test", info.getDatabase());
    assertEquals("app", info.getUsername());
    assertEquals(5000, info.getOperationTimeoutMillis());
    assertTrue(info.isTls());
    assertEquals("20", info.getOption("maxPoolSize"));
    assertEquals("secondary", info.getOption("readPreference"));
    assertFalse(info.toString().contains("s3cret"), info.toString());

    DatabaseConnectionInfo uri = DatabaseConnectionInfo.builder().uri("mongodb://app:s3cret@db1/shop").build();
    assertFalse(uri.toString().contains("s3cret"), uri.toString());
  }

  @Test
  void connectionModesOpenShareAndReconnect() throws Exception {
    DatabaseConnectionInfo info = DatabaseConnectionInfo.builder().database("modes").build();

    DatabaseConnection perIteration = new DatabaseConnection("memory", info, ConnectionMode.PER_ITERATION, "t");
    for (int i = 0; i < 3; i++) {
      perIteration.beforeIteration();
      assertTrue(perIteration.healthCheck());
      perIteration.afterIteration();
    }
    assertEquals(3, perIteration.getConnectCount());
    assertFalse(perIteration.isOpen());

    DatabaseConnection s1 = new DatabaseConnection("memory", info, ConnectionMode.SHARED, "t");
    DatabaseConnection s2 = new DatabaseConnection("memory", info, ConnectionMode.SHARED, "t");
    assertSame(s1.open(), s2.open(), "shared connections use one adapter");
    s1.close();
    assertTrue(s2.healthCheck(), "still open for the remaining user");
    s2.close();

    DatabaseConnection own = new DatabaseConnection("memory", info, ConnectionMode.PER_THREAD, "t");
    DatabaseAdapter first = own.open();
    assertNotEquals(first, own.reconnect());
    assertEquals(2, own.getConnectCount());
    own.close();

    assertThrows(IllegalArgumentException.class,
        () -> new DatabaseConnection("nosuchdb", info, ConnectionMode.PER_THREAD, "t").open());
  }

  @Test
  void abortClosesAnOwnConnectionButNotASharedOne() throws Exception {
    DatabaseConnectionInfo info = DatabaseConnectionInfo.builder().database("abort").build();

    DatabaseConnection own = new DatabaseConnection("memory", info, ConnectionMode.PER_THREAD, "t");
    own.open();
    assertTrue(own.abort());
    long deadline = System.currentTimeMillis() + 5_000;
    while (own.healthCheck()) {
      assertTrue(System.currentTimeMillis() < deadline, "the adapter was closed");
      Thread.sleep(10);
    }
    own.reconnect();
    assertTrue(own.healthCheck(), "usable again after a reconnect");
    own.close();

    DatabaseConnection shared = new DatabaseConnection("memory", info, ConnectionMode.SHARED, "t");
    shared.open();
    assertFalse(shared.abort(), "closing a shared connection would fail every thread using it");
    assertTrue(shared.healthCheck());
    shared.close();
  }

  @Test
  void sharedModeRequiresAThreadSafeAdapter() {
    DatabaseAdapterRegistry.register("single-threaded", SingleThreadedAdapter.class);
    DatabaseConnection c = new DatabaseConnection("single-threaded",
        DatabaseConnectionInfo.builder().build(), ConnectionMode.SHARED, "t");
    assertThrows(IllegalStateException.class, c::open);
  }

  @Test
  void registryFindsServicesAndClassNames() {
    assertTrue(DatabaseAdapterRegistry.getAdapterNames().contains("memory"));
    assertTrue(DatabaseAdapterRegistry.newAdapter("MEMORY") instanceof InMemoryAdapter);
    assertTrue(DatabaseAdapterRegistry.newAdapter(InMemoryAdapter.class.getName()) instanceof InMemoryAdapter);
    Set<String> unique = new HashSet<>(DatabaseAdapterRegistry.getAdapterNames());
    assertEquals(unique.size(), DatabaseAdapterRegistry.getAdapterNames().size());
  }

  @Test
  void genericClassificationRecognisesCommonFailures() {
    assertEquals(ErrorCategory.TIMEOUT, ErrorCategory.classifyGeneric(new java.net.SocketTimeoutException()));
    assertEquals(ErrorCategory.CONNECTION, ErrorCategory.classifyGeneric(new RuntimeException(new java.net.ConnectException())));
    assertEquals(ErrorCategory.DUPLICATE_KEY, ErrorCategory.classifyGeneric(new RuntimeException("E11000 duplicate key error")));
    assertEquals(ErrorCategory.CONFLICT, ErrorCategory.classifyGeneric(new RuntimeException("Deadlock found")));
    assertEquals(ErrorCategory.OTHER, ErrorCategory.classifyGeneric(new RuntimeException("boom")));
  }

  /** An adapter that does not claim thread safety. */
  public static class SingleThreadedAdapter extends InMemoryAdapter {
    @Override
    public String getName() {
      return "single-threaded";
    }

    @Override
    public boolean isThreadSafe() {
      return false;
    }
  }
}
