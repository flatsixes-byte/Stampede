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

import java.util.function.Function;

import com.mongodb.ClientSessionOptions;
import com.mongodb.ReadConcern;
import com.mongodb.ReadConcernLevel;
import com.mongodb.ReadPreference;
import com.mongodb.TransactionOptions;
import com.mongodb.WriteConcern;
import com.mongodb.client.ClientSession;
import com.mongodb.client.MongoCollection;
import org.bson.Document;

import org.stressframework.core.TestData;
import org.stressframework.db.DatabaseAdapter;
import org.stressframework.db.Target;

/**
 * What the MongoDB testers share: per-test write concern, read preference
 * and read concern (parameters {@code write-concern}, {@code journal},
 * {@code read-preference}, {@code read-concern}), and the thread's session
 * for causally consistent reads ({@code causal-consistency}) and
 * multi-document transactions ({@code transactions}).
 */
final class MongoTestSupport {

  private final String testType;
  private final WriteConcern writeConcern;
  private final ReadPreference readPreference;
  private final ReadConcern readConcern;
  private final boolean causal;
  private final boolean transactions;

  private MongoDbAdapter sessionAdapter;
  private ClientSession session;

  MongoTestSupport(String testType, WriteConcern writeConcern, ReadPreference readPreference,
      ReadConcern readConcern, boolean causal, boolean transactions) {
    this.testType = testType;
    this.writeConcern = writeConcern;
    this.readPreference = readPreference;
    this.readConcern = readConcern;
    this.causal = causal;
    this.transactions = transactions;
  }

  static MongoTestSupport from(TestData data, String testType) {
    String rp = data.getParameter("read-preference");
    String rc = data.getParameter("read-concern");
    return new MongoTestSupport(testType,
        MongoDbAdapter.writeConcern(data.getParameter("write-concern"), data.getParameter("journal")),
        rp == null ? null : ReadPreference.valueOf(rp.trim()),
        rc == null ? null : new ReadConcern(ReadConcernLevel.fromString(rc.trim())),
        data.getBooleanParameter("causal-consistency", false),
        data.getBooleanParameter("transactions", false));
  }

  /** A parameter that must be one of {@code allowed}; the first is the default. */
  static String choice(TestData data, String param, String... allowed) {
    String v = data.getParameter(param, allowed[0]).trim().toLowerCase(java.util.Locale.ROOT);
    for (String a : allowed) {
      if (a.equals(v)) {
        return v;
      }
    }
    throw new IllegalArgumentException(param + " must be one of " + String.join(", ", allowed) + ", not " + v);
  }

  boolean usesTransactions() {
    return transactions;
  }

  /** The adapter as a MongoDB adapter, or a clear error if the test names another. */
  MongoDbAdapter mongo(DatabaseAdapter adapter) {
    if (!(adapter instanceof MongoDbAdapter)) {
      throw new IllegalStateException(testType + " needs <adapter>mongodb</adapter>, not " + adapter.getName());
    }
    return (MongoDbAdapter) adapter;
  }

  /** The target's collection with this test's write concern, read preference and read concern. */
  MongoCollection<Document> collection(MongoDbAdapter adapter, Target target) {
    MongoCollection<Document> c = adapter.collection(target);
    if (writeConcern != null) {
      c = c.withWriteConcern(writeConcern);
    }
    if (readPreference != null) {
      c = c.withReadPreference(readPreference);
    }
    if (readConcern != null) {
      c = c.withReadConcern(readConcern);
    }
    return c;
  }

  /** The thread's session, or null when neither causal consistency nor transactions are on. */
  ClientSession session(MongoDbAdapter adapter) {
    if (!causal && !transactions) {
      return null;
    }
    if (adapter != sessionAdapter || session == null) {
      close();
      session = adapter.client().startSession(ClientSessionOptions.builder().causallyConsistent(causal).build());
      sessionAdapter = adapter;
    }
    return session;
  }

  /** Runs a write, in its own transaction when transactions are on (retried by the driver on transient errors). */
  <T> T write(MongoDbAdapter adapter, Function<ClientSession, T> op) {
    ClientSession s = session(adapter);
    if (!transactions) {
      return op.apply(s);
    }
    TransactionOptions.Builder options = TransactionOptions.builder().readPreference(ReadPreference.primary());
    if (writeConcern != null) {
      options.writeConcern(writeConcern);
    }
    return s.withTransaction(() -> op.apply(s), options.build());
  }

  /** Fails with an explanation if transactions are on but the server is a standalone. */
  void checkTransactionsSupported(MongoDbAdapter adapter) {
    if (!transactions) {
      return;
    }
    Document hello = adapter.database().runCommand(new Document("hello", 1));
    boolean replicaSet = hello.containsKey("setName");
    boolean mongos = "isdbgrid".equals(hello.getString("msg"));
    if (!replicaSet && !mongos) {
      throw new IllegalArgumentException("transactions need a replica set or sharded cluster, but this server is"
          + " a standalone. On one machine: start mongod with --replSet rs0, run rs.initiate() once in mongosh,"
          + " and connect with ?directConnection=true or the direct-connection option.");
    }
  }

  void close() {
    if (session != null) {
      try {
        session.close();
      } catch (RuntimeException ignored) {
        // the client may already be closed
      }
      session = null;
      sessionAdapter = null;
    }
  }

  String describe() {
    StringBuilder sb = new StringBuilder();
    if (writeConcern != null) {
      sb.append(" write-concern=").append(writeConcern.getWString() != null ? writeConcern.getWString() : writeConcern.getWObject());
    }
    if (readPreference != null) {
      sb.append(" read-preference=").append(readPreference.getName());
    }
    if (readConcern != null) {
      sb.append(" read-concern=").append(readConcern.asDocument().toJson());
    }
    if (causal) {
      sb.append(" causal-consistency");
    }
    if (transactions) {
      sb.append(" transactions");
    }
    return sb.toString().trim();
  }
}
