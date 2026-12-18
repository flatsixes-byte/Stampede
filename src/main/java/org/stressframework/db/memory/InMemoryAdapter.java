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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.LongAdder;

import org.stressframework.db.DatabaseAdapter;
import org.stressframework.db.DatabaseConnectionInfo;
import org.stressframework.db.DatabaseException;
import org.stressframework.db.ErrorCategory;
import org.stressframework.db.Records;
import org.stressframework.db.Target;
import org.stressframework.db.querygen.QueryDialect;
import org.stressframework.results.ServerSample;

/**
 * A thread-safe in-memory database, used to try out the database testers
 * without a real database, in unit tests, and as the reference
 * implementation for writing adapters.
 *
 * <p>Data lives for the life of the JVM and is shared by every adapter
 * instance that opens the same database name (the connection's
 * {@code database}, or a {@code memory:<name>} URI; default
 * {@code default}), so separate connections see the same data, as with a
 * real server.
 *
 * <p>Connection options: {@code latency-ms} (simulated latency per
 * operation, default 0) and {@code failure-rate} (0.0-1.0 chance an
 * operation fails with a simulated timeout, default 0).
 * {@code server-metrics=denied} makes {@link #serverMetrics()} refuse, as a
 * database user without the right to read the server's statistics would.
 *
 * <p>Commands for {@code SetupTester}: {@code create}, {@code drop},
 * {@code clear}, {@code count}, {@code drop-database}.
 * Queries: see {@link InMemoryQuery} (e.g. {@code qty >= :min and status = 'NEW'}).
 */
public class InMemoryAdapter implements DatabaseAdapter {

  public static final String NAME = "memory";

  private static final ConcurrentMap<String, ConcurrentMap<String, ConcurrentMap<Object, Map<String, Object>>>> DATABASES =
      new ConcurrentHashMap<>();

  /** Operations on each database, for {@link #serverMetrics()}. */
  private static final ConcurrentMap<String, LongAdder> OPERATIONS = new ConcurrentHashMap<>();

  private volatile ConcurrentMap<String, ConcurrentMap<Object, Map<String, Object>>> db;
  private LongAdder operations;
  private boolean metricsDenied;
  private String databaseName;
  private long latencyMillis;
  private double failureRate;

  @Override
  public String getName() {
    return NAME;
  }

  @Override
  public void open(DatabaseConnectionInfo info) {
    String name = info.getDatabase();
    if (name == null && info.getUri() != null && info.getUri().startsWith("memory:")) {
      name = info.getUri().substring("memory:".length());
    }
    databaseName = name == null || name.isEmpty() ? "default" : name;
    latencyMillis = info.getIntOption("latency-ms", 0);
    failureRate = info.getDoubleOption("failure-rate", 0.0);
    metricsDenied = "denied".equalsIgnoreCase(info.getOption("server-metrics", ""));
    db = DATABASES.computeIfAbsent(databaseName, n -> new ConcurrentHashMap<>());
    operations = OPERATIONS.computeIfAbsent(databaseName, n -> new LongAdder());
  }

  /** Records stored and operations done on this database, by every adapter using it. */
  @Override
  public ServerSample serverMetrics() throws DatabaseException {
    if (metricsDenied) {
      throw new DatabaseException(ErrorCategory.AUTHENTICATION, "not allowed to read the server's statistics");
    }
    long records = 0;
    for (Map<Object, Map<String, Object>> c : db.values()) {
      records += c.size();
    }
    return new ServerSample()
        .gauge("records.stored", records)
        .counter("operations.done", operations.sum());
  }

  @Override
  public boolean ping() {
    return db != null;
  }

  private ConcurrentMap<Object, Map<String, Object>> collection(Target target) throws DatabaseException {
    if (db == null) {
      throw new DatabaseException(ErrorCategory.CONNECTION, "in-memory adapter is not open");
    }
    if (target == null) {
      throw new IllegalArgumentException("no target given");
    }
    return db.computeIfAbsent(target.getName(), n -> new ConcurrentHashMap<>());
  }

  /** Simulated latency and failures. */
  private void simulate() throws DatabaseException, InterruptedException {
    if (operations != null) {
      operations.increment();
    }
    if (latencyMillis > 0) {
      Thread.sleep(latencyMillis);
    }
    if (failureRate > 0 && ThreadLocalRandom.current().nextDouble() < failureRate) {
      throw new DatabaseException(ErrorCategory.TIMEOUT, "simulated timeout");
    }
  }

  @Override
  public void insert(Target target, Map<String, Object> record) throws Exception {
    simulate();
    Object key = Records.getPath(record, target.getKeyField());
    if (key == null) {
      throw new DatabaseException(ErrorCategory.OTHER, "record has no value for key field " + target.getKeyField());
    }
    if (collection(target).putIfAbsent(key, Records.deepCopy(record)) != null) {
      throw new DatabaseException(ErrorCategory.DUPLICATE_KEY, "duplicate key " + key + " in " + target.getName());
    }
  }

  @Override
  public Map<String, Object> read(Target target, Object key) throws Exception {
    simulate();
    Map<String, Object> r = collection(target).get(key);
    return r == null ? null : Records.deepCopy(r);
  }

  @Override
  public boolean update(Target target, Object key, Map<String, Object> changes) throws Exception {
    simulate();
    return collection(target).computeIfPresent(key, (k, current) -> {
      Map<String, Object> copy = Records.deepCopy(current);
      Records.applyChanges(copy, changes);
      return copy;
    }) != null;
  }

  @Override
  public boolean delete(Target target, Object key) throws Exception {
    simulate();
    return collection(target).remove(key) != null;
  }

  @Override
  public long query(Target target, String query, Map<String, Object> params) throws Exception {
    simulate();
    InMemoryQuery q = InMemoryQuery.parse(query);
    long n = 0;
    for (Map<String, Object> r : collection(target).values()) {
      if (q.matches(r, params)) {
        n++;
      }
    }
    return n;
  }

  @Override
  public String execute(Target target, String command) throws Exception {
    String c = command.trim().toLowerCase();
    if (c.equals("drop-database")) {
      DATABASES.remove(databaseName);
      db = DATABASES.computeIfAbsent(databaseName, n -> new ConcurrentHashMap<>());
      return "dropped database " + databaseName;
    }
    if (target == null) {
      throw new IllegalArgumentException("command '" + command + "' needs a <target>");
    }
    switch (c) {
      case "create":
        collection(target);
        return "created " + target.getName();
      case "drop":
        return db.remove(target.getName()) != null ? "dropped " + target.getName() : target.getName() + " did not exist";
      case "clear": {
        ConcurrentMap<Object, Map<String, Object>> coll = collection(target);
        int n = coll.size();
        coll.clear();
        return "cleared " + n + " records from " + target.getName();
      }
      case "count":
        return target.getName() + " has " + collection(target).size() + " records";
      default:
        throw new IllegalArgumentException("unknown command '" + command
            + "' (in-memory adapter supports create, drop, clear, count, drop-database)");
    }
  }

  @Override
  public List<Map<String, Object>> sample(Target target, int max) throws Exception {
    simulate();
    List<Map<String, Object>> all = new ArrayList<>(collection(target).values());
    Collections.shuffle(all);
    List<Map<String, Object>> out = new ArrayList<>();
    for (Map<String, Object> r : all.subList(0, Math.min(max, all.size()))) {
      out.add(Records.deepCopy(r));
    }
    return out;
  }

  @Override
  public QueryDialect queryDialect() {
    return new InMemoryQueryDialect();
  }

  @Override
  public boolean isThreadSafe() {
    return true;
  }

  @Override
  public void close() {
    db = null;
  }

  /** Number of records in a target of a database (for tests and samples). */
  public static int size(String database, String target) {
    Map<String, ConcurrentMap<Object, Map<String, Object>>> d = DATABASES.get(database);
    Map<Object, Map<String, Object>> t = d == null ? null : d.get(target);
    return t == null ? 0 : t.size();
  }

  /** Removes every in-memory database (for tests). */
  public static void dropAll() {
    DATABASES.clear();
  }
}
