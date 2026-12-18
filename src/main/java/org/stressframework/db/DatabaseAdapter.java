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

import java.util.List;
import java.util.Map;

import org.stressframework.db.querygen.QueryDialect;
import org.stressframework.results.ServerSample;

/**
 * The database-specific part of database testing. The generic testers
 * ({@link LoadTester}, {@link CRUDTester}, {@link QueryTester},
 * {@link SetupTester}) do everything else - data generation, timing,
 * verification, statistics, connection handling - and call an adapter only
 * to talk to the database.
 *
 * <p>Records are {@code Map<String, Object>}; values are the Java types of
 * {@link FieldType} and may be nested maps and lists. Change maps passed to
 * {@link #update} use dotted paths ({@code address.city}) for nested fields.
 *
 * <p>Adapters need a public no-argument constructor and are registered with
 * {@link DatabaseAdapterRegistry}, typically by listing them in
 * {@code META-INF/services/org.stressframework.db.DatabaseAdapter}.
 * {@link DatabaseConnection} creates one instance per connection; an
 * adapter only has to be thread-safe if {@link #isThreadSafe()} says so,
 * which allows a connection to be shared between threads.
 */
public interface DatabaseAdapter extends AutoCloseable {

  /** The name test files use in {@code <adapter>}, e.g. {@code mongodb}. */
  String getName();

  /**
   * The database server's own statistics (connections, operations, cache,
   * queues), sampled every few seconds through a run into
   * {@code server-metrics.jsonl}, the report and {@code /metrics}. Called on
   * an adapter of its own, opened for the purpose. Null, the default, when
   * the adapter reads none. Throwing (e.g. a user not allowed to read them)
   * stops the sampling for the run, with one note; the run carries on.
   */
  default ServerSample serverMetrics() throws Exception {
    return null;
  }

  /** Opens the connection or client. Called once before any operation. */
  void open(DatabaseConnectionInfo info) throws Exception;

  /** A cheap round trip to the database to check the connection is usable. */
  boolean ping();

  /** Inserts a new record; a duplicate key should be reported as {@link ErrorCategory#DUPLICATE_KEY}. */
  void insert(Target target, Map<String, Object> record) throws Exception;

  /**
   * Inserts several records in one round trip where the database supports
   * it. The default inserts them one at a time.
   *
   * @return the number of records inserted
   */
  default int insertBatch(Target target, List<Map<String, Object>> records) throws Exception {
    for (Map<String, Object> r : records) {
      insert(target, r);
    }
    return records.size();
  }

  /** The record with this key, or null if there is none. */
  Map<String, Object> read(Target target, Object key) throws Exception;

  /**
   * Changes fields of the record with this key.
   *
   * @return false if there was no such record
   */
  boolean update(Target target, Object key, Map<String, Object> changes) throws Exception;

  /**
   * Deletes the record with this key.
   *
   * @return false if there was no such record
   */
  boolean delete(Target target, Object key) throws Exception;

  /**
   * Runs a query and reads every result, so the full cost is measured.
   * The query text is in the adapter's own language (a JSON filter, CQL,
   * SQL, ...); {@code params} holds typed values for its placeholders.
   *
   * @return the number of results
   */
  long query(Target target, String query, Map<String, Object> params) throws Exception;

  /**
   * Runs an adapter-specific administrative command, such as creating or
   * dropping the target or building an index. Used by {@link SetupTester}.
   *
   * @return a short description of the outcome, for the log
   */
  default String execute(Target target, String command) throws Exception {
    throw new UnsupportedOperationException(getName() + " adapter does not support commands");
  }

  /**
   * Up to {@code max} records from the target, chosen at random where the
   * database supports it. Used to generate queries from existing data.
   */
  default List<Map<String, Object>> sample(Target target, int max) throws Exception {
    throw new UnsupportedOperationException(getName() + " adapter cannot sample records");
  }

  /** How to write generated queries in this adapter's language; null if it cannot. */
  default QueryDialect queryDialect() {
    return null;
  }

  /** Maps a failure to an {@link ErrorCategory}; override for driver-specific exceptions. */
  default ErrorCategory classify(Throwable t) {
    return ErrorCategory.classifyGeneric(t);
  }

  /** True if one instance may be used by several threads at once (enables shared connections). */
  default boolean isThreadSafe() {
    return false;
  }

  /**
   * The connection mode testers use when the test file sets none. Drivers
   * whose client pools connections for many threads should prefer
   * {@link ConnectionMode#SHARED}.
   */
  default ConnectionMode preferredConnectionMode() {
    return ConnectionMode.PER_THREAD;
  }

  /** The key field when the test file sets none, or null for {@link Target#DEFAULT_KEY}. */
  default String defaultKeyField() {
    return null;
  }

  /**
   * True if the driver recovers from connection failures by itself (for
   * example by re-discovering servers and rebuilding its pool), so testers
   * should not close and reopen the connection after one.
   */
  default boolean reconnectsAutomatically() {
    return false;
  }

  /** Closes the connection. Must not throw. */
  @Override
  void close();
}
