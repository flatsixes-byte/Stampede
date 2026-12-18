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

import java.util.HashMap;
import java.util.Map;

import org.stressframework.results.ResponseTimeStats;
import org.stressframework.results.RunResults;

/**
 * Owns a tester's connection to the database, whatever the database:
 * creating the adapter, opening and closing it according to the
 * {@link ConnectionMode}, health checks and reconnects. The time taken to
 * connect is recorded as its own statistic, {@code <statsName>.connect}.
 *
 * <p>Typical use by a tester: {@link #open()} in connect, then
 * {@link #beforeIteration()} / {@link #getAdapter()} / {@link #afterIteration()}
 * around each operation, {@link #reconnect()} after a connection failure,
 * and {@link #close()} at the end.
 */
public class DatabaseConnection implements AutoCloseable {

  /** Shared adapters with reference counts, keyed by adapter name + connection settings. */
  private static final Map<String, Shared> SHARED = new HashMap<>();

  private static final class Shared {
    final DatabaseAdapter adapter;
    int references;

    Shared(DatabaseAdapter adapter) {
      this.adapter = adapter;
    }
  }

  private final String adapterName;
  private final DatabaseConnectionInfo info;
  private final ConnectionMode mode;
  private final String statsName;
  // volatile so abort() can read it without the lock a stuck call may hold
  private volatile DatabaseAdapter adapter;
  private String sharedKey;
  private long connectCount;
  private volatile String testFile;

  public DatabaseConnection(String adapterName, DatabaseConnectionInfo info, ConnectionMode mode, String statsName) {
    this.adapterName = adapterName;
    this.info = info;
    this.mode = mode == null ? ConnectionMode.PER_THREAD : mode;
    this.statsName = statsName == null ? adapterName : statsName;
  }

  public String getAdapterName() {
    return adapterName;
  }

  /** The test file whose connects these are, for operations.csv.gz's test column. */
  public void setTestFile(String testFile) {
    this.testFile = testFile;
  }

  public DatabaseConnectionInfo getInfo() {
    return info;
  }

  public ConnectionMode getMode() {
    return mode;
  }

  /** Number of times this object has opened a connection (including reconnects). */
  public long getConnectCount() {
    return connectCount;
  }

  public synchronized boolean isOpen() {
    return adapter != null;
  }

  /** Opens the connection if it is not open, timing the attempt; returns the adapter. */
  public synchronized DatabaseAdapter open() throws Exception {
    if (adapter != null) {
      return adapter;
    }
    long start = System.nanoTime();
    boolean ok = false;
    try {
      adapter = mode == ConnectionMode.SHARED ? acquireShared() : openNew();
      connectCount++;
      ok = true;
      ServerMetricsPoller.ensureStarted(adapterName, info);
      return adapter;
    } finally {
      long nanos = System.nanoTime() - start;
      ResponseTimeStats.global().recordNanos(statsName + ".connect", nanos, -1L, ok);
      String thread = Thread.currentThread().getName();
      RunResults.logOperation(thread.startsWith("stress-") ? thread.substring("stress-".length()) : thread,
          testFile, statsName + ".connect", ok, nanos, null);
    }
  }

  private DatabaseAdapter openNew() throws Exception {
    DatabaseAdapter a = DatabaseAdapterRegistry.newAdapter(adapterName);
    try {
      a.open(info);
    } catch (Exception e) {
      a.close();
      throw e;
    }
    return a;
  }

  private DatabaseAdapter acquireShared() throws Exception {
    String key = adapterName.toLowerCase() + "|" + info.sharingKey();
    synchronized (SHARED) {
      Shared s = SHARED.get(key);
      if (s == null) {
        DatabaseAdapter a = openNew();
        if (!a.isThreadSafe()) {
          a.close();
          throw new IllegalStateException("the " + adapterName
              + " adapter is not thread-safe, so connection-mode shared cannot be used");
        }
        s = new Shared(a);
        SHARED.put(key, s);
      }
      s.references++;
      sharedKey = key;
      return s.adapter;
    }
  }

  /** The open adapter. */
  public synchronized DatabaseAdapter getAdapter() {
    if (adapter == null) {
      throw new IllegalStateException("database connection is not open");
    }
    return adapter;
  }

  /** True if the connection is open and answers a ping. */
  public synchronized boolean healthCheck() {
    if (adapter == null) {
      return false;
    }
    try {
      return adapter.ping();
    } catch (RuntimeException e) {
      return false;
    }
  }

  /** Closes and reopens the connection (after a connection failure). */
  public synchronized DatabaseAdapter reconnect() throws Exception {
    close();
    return open();
  }

  /** Call before each operation: opens a new connection in per-iteration mode. */
  public void beforeIteration() throws Exception {
    if (mode == ConnectionMode.PER_ITERATION || !isOpen()) {
      open();
    }
  }

  /** Call after each operation: closes the connection in per-iteration mode. */
  public void afterIteration() {
    if (mode == ConnectionMode.PER_ITERATION) {
      close();
    }
  }

  /**
   * Makes a stuck call on this connection fail by closing its adapter, on a
   * separate thread so the caller (the stall watchdog) never blocks. Takes no
   * lock. Does nothing for a shared connection, since closing it would fail
   * every other thread using it. Call {@link #reconnect()} afterwards.
   *
   * @return true if a close was started
   */
  public boolean abort() {
    DatabaseAdapter a = adapter;
    if (a == null || mode == ConnectionMode.SHARED) {
      return false;
    }
    Thread closer = new Thread(a::close, "abort-" + statsName);
    closer.setDaemon(true);
    closer.start();
    return true;
  }

  /** Releases the connection; a shared connection closes when its last user releases it. */
  @Override
  public synchronized void close() {
    if (adapter == null) {
      return;
    }
    DatabaseAdapter a = adapter;
    adapter = null;
    if (sharedKey != null) {
      synchronized (SHARED) {
        Shared s = SHARED.get(sharedKey);
        if (s != null && --s.references <= 0) {
          SHARED.remove(sharedKey);
          s.adapter.close();
        }
      }
      sharedKey = null;
    } else {
      a.close();
    }
  }

  @Override
  public String toString() {
    return adapterName + " " + info + " (" + mode.name().toLowerCase().replace('_', '-') + ")";
  }
}
