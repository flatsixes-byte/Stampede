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

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import com.mongodb.AuthenticationMechanism;
import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.MongoCommandException;
import com.mongodb.MongoCompressor;
import com.mongodb.MongoCredential;
import com.mongodb.ReadConcern;
import com.mongodb.ReadConcernLevel;
import com.mongodb.ReadPreference;
import com.mongodb.ServerAddress;
import com.mongodb.WriteConcern;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Aggregates;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.InsertManyOptions;
import com.mongodb.client.model.SearchIndexModel;
import com.mongodb.client.model.SearchIndexType;
import com.mongodb.client.model.Updates;
import com.mongodb.client.result.InsertManyResult;
import org.bson.Document;
import org.bson.UuidRepresentation;
import org.bson.conversions.Bson;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

import org.stressframework.db.ConnectionMode;
import org.stressframework.db.DatabaseAdapter;
import org.stressframework.db.DatabaseConnectionInfo;
import org.stressframework.db.DatabaseException;
import org.stressframework.db.ErrorCategory;
import org.stressframework.db.Target;
import org.stressframework.db.querygen.QueryDialect;
import org.stressframework.results.ServerSample;
import org.stressframework.util.XmlUtils;

/**
 * MongoDB adapter ({@code <adapter>mongodb</adapter>}). Targets are
 * collections; records are documents; dotted field names are nested fields.
 *
 * <h3>Connection</h3>
 * {@code uri} (a {@code mongodb://} or {@code mongodb+srv://} connection
 * string; any of its options work) or {@code host}/{@code port}/{@code hosts}
 * (default {@code localhost:27017}; IPv6 as {@code [::1]:27017}),
 * {@code username}, {@code password}, {@code database} (else the one in the
 * URI, else {@code test}), {@code connect-timeout}, {@code timeout} (socket
 * read timeout), {@code tls}. A username and password given separately need
 * no URL-encoding; in a URI, special characters must be percent-encoded.
 * Options:
 * <table>
 *   <caption>connection options</caption>
 *   <tr><td>auth-source</td><td>credential database: the URI's authSource, else {@code $external} for
 *       X.509/PLAIN/GSSAPI/AWS, else {@code admin}</td></tr>
 *   <tr><td>auth-mechanism</td><td>{@code SCRAM-SHA-256}, {@code SCRAM-SHA-1}, {@code MONGODB-X509},
 *       {@code PLAIN} (LDAP), {@code GSSAPI} (Kerberos), {@code MONGODB-AWS}; default: negotiated SCRAM</td></tr>
 *   <tr><td>verify-connection</td><td>ping when opening, so connect time is real and bad settings fail
 *       at once (default true; the driver itself connects lazily)</td></tr>
 *   <tr><td>direct-connection</td><td>true to talk only to the given host, without replica-set
 *       discovery (needed when members' configured hostnames do not resolve from here)</td></tr>
 *   <tr><td>replica-set</td><td>the replica set name to require</td></tr>
 *   <tr><td>max-connecting</td><td>connections a pool may open at once (driver default 2)</td></tr>
 *   <tr><td>max-idle-ms</td><td>close pooled connections idle this long</td></tr>
 *   <tr><td>compressors</td><td>{@code zlib} (snappy and zstd need extra jars; use the URI)</td></tr>
 *   <tr><td>tls-ca-file</td><td>PEM file of CA certificates to trust (self-signed or private CA)</td></tr>
 *   <tr><td>tls-keystore, tls-keystore-password</td><td>PKCS#12 file with the client certificate
 *       (for {@code MONGODB-X509})</td></tr>
 *   <tr><td>app-name</td><td>shown in server logs and currentOp, default {@code stampede}</td></tr>
 *   <tr><td>max-pool-size, min-pool-size</td><td>connection pool size per client</td></tr>
 *   <tr><td>max-wait-ms</td><td>how long to wait for a pooled connection</td></tr>
 *   <tr><td>server-selection-timeout</td><td>ms to find a suitable server</td></tr>
 *   <tr><td>write-concern</td><td>{@code majority}, {@code 1}, {@code 0}, ...</td></tr>
 *   <tr><td>journal</td><td>true to wait for the journal on writes</td></tr>
 *   <tr><td>read-preference</td><td>{@code primary}, {@code secondaryPreferred}, ...</td></tr>
 *   <tr><td>read-concern</td><td>{@code local}, {@code majority}, ...</td></tr>
 *   <tr><td>retry-writes, retry-reads</td><td>true or false</td></tr>
 *   <tr><td>tls-allow-invalid-hostnames</td><td>true to skip hostname checks</td></tr>
 * </table>
 * A {@code MongoClient} is thread-safe and pools connections, so
 * {@code connection-mode} {@code shared} (one client for every thread) is
 * how applications normally use MongoDB; {@code per-thread} gives every
 * thread its own client and pool (up to max-pool-size connections each, so
 * set it low), and {@code per-iteration} tests connection storms. The driver
 * recovers from network errors and elections by itself, so testers do not
 * close and reopen the client after connection failures.
 *
 * <h3>Keys</h3>
 * The key field is usually {@code _id}. With any other key field, the
 * adapter creates a unique index on it the first time it uses the target,
 * so duplicates are detected; turn that off with the target option
 * {@code key-index=false}.
 *
 * <h3>Queries</h3>
 * See {@link MongoQuery}: a JSON filter, a find with sort/limit/projection,
 * or an aggregation pipeline, with typed {@code :name} placeholders. Every
 * result is read from the cursor so the full cost is measured.
 *
 * <h3>Commands (SetupTester)</h3>
 * {@code create}, {@code drop}, {@code clear}, {@code count},
 * {@code drop-database}, {@code index {json}}, {@code unique-index {json}},
 * {@code drop-indexes}, {@code ping} and {@code command {json}} (runs any
 * database command, e.g. {@code command {"collMod": "orders", ...}}).
 *
 * <h3>Target options</h3>
 * {@code ordered} (batch inserts stop at the first error; default true),
 * {@code key-index} (see above).
 */
public class MongoDbAdapter implements DatabaseAdapter {

  public static final String NAME = "mongodb";

  private static final String DEFAULT_DATABASE = "test";
  private static final int NAMESPACE_EXISTS = 48;
  private static final int MAX_CACHED_QUERIES = 256;

  private MongoClient client;
  private MongoDatabase database;
  private final Set<String> keyIndexed = ConcurrentHashMap.newKeySet();
  private final Map<String, MongoQuery> queries = new ConcurrentHashMap<>();

  @Override
  public String getName() {
    return NAME;
  }

  @Override
  public void open(DatabaseConnectionInfo info) throws DatabaseException {
    MongoClientSettings settings = settings(info);
    client = MongoClients.create(settings);
    database = client.getDatabase(databaseName(info));
    if (XmlUtils.parseBoolean(info.getOption("verify-connection"), true)) {
      try {
        database.runCommand(new Document("ping", 1));
      } catch (RuntimeException e) {
        close();
        ErrorCategory category = MongoErrors.classify(e);
        throw new DatabaseException(category, "cannot connect to " + info + ": " + e.getMessage()
            + connectionHint(info, category), e);
      }
    }
  }

  /** True for MongoDB Atlas (an SRV connection string or a *.mongodb.net host). */
  static boolean isAtlas(DatabaseConnectionInfo info) {
    String where = info.getUri() != null ? info.getUri() : String.join(",", info.getHosts());
    return where.startsWith("mongodb+srv://") || where.contains(".mongodb.net");
  }

  /** What to check when a connection fails, for a local server or for Atlas. */
  static String connectionHint(DatabaseConnectionInfo info, ErrorCategory category) {
    boolean atlas = isAtlas(info);
    switch (category) {
      case TIMEOUT:
      case CONNECTION:
        return atlas
            ? " - for Atlas, check that this machine's public IP address is on the project's Network Access list,"
                + " that the cluster is not paused, and that DNS can resolve SRV records (mongodb+srv)"
            : " - check that mongod is running and listening there (brew services list; brew services start"
                + " mongodb-community), and for a replica set member try the direct-connection option";
      case AUTHENTICATION:
        return atlas
            ? " - for Atlas, use a database user from Database Access (not your Atlas login),"
                + " and check its password and roles"
            : " - check the username, password and auth-source (the database the user was created in)";
      default:
        return "";
    }
  }

  /** The client settings for a connection; package-private for tests. */
  static MongoClientSettings settings(DatabaseConnectionInfo info) {
    requireResolved("uri", info.getUri());
    requireResolved("username", info.getUsername());
    requireResolved("password", info.getPassword());
    MongoClientSettings.Builder b = MongoClientSettings.builder();
    if (info.getUri() != null) {
      b.applyConnectionString(new ConnectionString(info.getUri()));
    } else {
      List<ServerAddress> addresses = new ArrayList<>();
      for (String h : info.getHosts()) {
        addresses.add(serverAddress(h));
      }
      if (addresses.isEmpty()) {
        addresses.add(new ServerAddress("localhost", 27017));
      }
      b.applyToClusterSettings(c -> c.hosts(addresses));
    }
    MongoCredential cred = credential(info);
    if (cred != null) {
      b.credential(cred);
    }
    String direct = info.getOption("direct-connection");
    String replicaSet = info.getOption("replica-set");
    if (direct != null || replicaSet != null) {
      b.applyToClusterSettings(c -> {
        if (direct != null) {
          c.mode(XmlUtils.parseBoolean(direct, false)
              ? com.mongodb.connection.ClusterConnectionMode.SINGLE
              : com.mongodb.connection.ClusterConnectionMode.MULTIPLE);
        }
        if (replicaSet != null) {
          c.requiredReplicaSetName(replicaSet);
        }
      });
    }
    String compressors = info.getOption("compressors");
    if (compressors != null) {
      List<MongoCompressor> list = new ArrayList<>();
      for (String c : compressors.split("[,\\s]+")) {
        if (c.equalsIgnoreCase("zlib")) {
          list.add(MongoCompressor.createZlibCompressor());
        } else if (!c.isEmpty()) {
          throw new IllegalArgumentException("compressor " + c + " is not supported here; use zlib, or"
              + " ?compressors= in the URI with the compression library on the classpath");
        }
      }
      b.compressorList(list);
    }
    b.applicationName(info.getOption("app-name", "stampede"));
    b.uuidRepresentation(UuidRepresentation.STANDARD);

    int connectTimeout = info.getConnectTimeoutMillis();
    int readTimeout = info.getOperationTimeoutMillis();
    if (connectTimeout > 0 || readTimeout > 0) {
      b.applyToSocketSettings(s -> {
        if (connectTimeout > 0) {
          s.connectTimeout(connectTimeout, TimeUnit.MILLISECONDS);
        }
        if (readTimeout > 0) {
          s.readTimeout(readTimeout, TimeUnit.MILLISECONDS);
        }
      });
    }
    int selection = info.getIntOption("server-selection-timeout", 0);
    if (selection > 0) {
      b.applyToClusterSettings(c -> c.serverSelectionTimeout(selection, TimeUnit.MILLISECONDS));
    }
    int maxPool = info.getIntOption("max-pool-size", 0);
    int minPool = info.getIntOption("min-pool-size", -1);
    int maxWait = info.getIntOption("max-wait-ms", -1);
    int maxConnecting = info.getIntOption("max-connecting", 0);
    int maxIdle = info.getIntOption("max-idle-ms", -1);
    if (maxPool > 0 || minPool >= 0 || maxWait >= 0 || maxConnecting > 0 || maxIdle >= 0) {
      b.applyToConnectionPoolSettings(p -> {
        if (maxPool > 0) {
          p.maxSize(maxPool);
        }
        if (minPool >= 0) {
          p.minSize(minPool);
        }
        if (maxWait >= 0) {
          p.maxWaitTime(maxWait, TimeUnit.MILLISECONDS);
        }
        if (maxConnecting > 0) {
          p.maxConnecting(maxConnecting);
        }
        if (maxIdle >= 0) {
          p.maxConnectionIdleTime(maxIdle, TimeUnit.MILLISECONDS);
        }
      });
    }
    String caFile = info.getOption("tls-ca-file");
    String keystore = info.getOption("tls-keystore");
    if (info.isTls() || caFile != null || keystore != null) {
      boolean anyHost = XmlUtils.parseBoolean(info.getOption("tls-allow-invalid-hostnames"), false);
      SSLContext context = caFile == null && keystore == null ? null
          : sslContext(caFile, keystore, info.getOption("tls-keystore-password", ""));
      b.applyToSslSettings(s -> {
        s.enabled(true).invalidHostNameAllowed(anyHost);
        if (context != null) {
          s.context(context);
        }
      });
    }
    WriteConcern wc = writeConcern(info);
    if (wc != null) {
      b.writeConcern(wc);
    }
    String readPref = info.getOption("read-preference");
    if (readPref != null) {
      b.readPreference(ReadPreference.valueOf(readPref));
    }
    String readConcern = info.getOption("read-concern");
    if (readConcern != null) {
      b.readConcern(new ReadConcern(ReadConcernLevel.fromString(readConcern)));
    }
    if (info.getOption("retry-writes") != null) {
      b.retryWrites(XmlUtils.parseBoolean(info.getOption("retry-writes"), true));
    }
    if (info.getOption("retry-reads") != null) {
      b.retryReads(XmlUtils.parseBoolean(info.getOption("retry-reads"), true));
    }
    return b.build();
  }

  /** Fails clearly when a ${VARIABLE} was left in a setting because the variable is not set. */
  private static void requireResolved(String setting, String value) {
    if (value != null) {
      java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\$\\{([^}]+)}").matcher(value);
      if (m.find()) {
        throw new IllegalArgumentException("the " + setting + " uses ${" + m.group(1) + "}, but no environment"
            + " variable or system property " + m.group(1) + " is set");
      }
    }
  }

  /** {@code host}, {@code host:port}, {@code [ipv6]} or {@code [ipv6]:port}. */
  static ServerAddress serverAddress(String h) {
    String host = h.trim();
    if (host.startsWith("[")) {
      int close = host.indexOf(']');
      String addr = host.substring(1, close);
      return close + 1 < host.length() && host.charAt(close + 1) == ':'
          ? new ServerAddress(addr, Integer.parseInt(host.substring(close + 2)))
          : new ServerAddress(addr);
    }
    int colon = host.lastIndexOf(':');
    if (colon > 0 && host.indexOf(':') == colon) {
      return new ServerAddress(host.substring(0, colon), Integer.parseInt(host.substring(colon + 1)));
    }
    return new ServerAddress(host);
  }

  /** The credential for the given username and mechanism, or null if there is no username. */
  static MongoCredential credential(DatabaseConnectionInfo info) {
    String user = info.getUsername();
    String mechanism = info.getOption("auth-mechanism");
    if (user == null && mechanism == null) {
      return null;
    }
    String m = mechanism == null ? null : mechanism.trim().toUpperCase(Locale.ROOT);
    char[] password = info.getPassword() == null ? null : info.getPassword().toCharArray();
    String uriSource = null;
    if (info.getUri() != null) {
      MongoCredential fromUri = new ConnectionString(info.getUri()).getCredential();
      uriSource = fromUri == null ? null : fromUri.getSource();
    }
    String source = info.getOption("auth-source", uriSource);
    if (m == null || m.startsWith("SCRAM")) {
      if (user == null) {
        throw new IllegalArgumentException("SCRAM authentication needs a username");
      }
      char[] pw = password == null ? new char[0] : password;
      String src = source == null ? "admin" : source;
      if (m == null) {
        return MongoCredential.createCredential(user, src, pw);
      }
      return m.equals("SCRAM-SHA-1")
          ? MongoCredential.createScramSha1Credential(user, src, pw)
          : MongoCredential.createScramSha256Credential(user, src, pw);
    }
    switch (AuthenticationMechanism.fromMechanismName(m)) {
      case MONGODB_X509:
        return user == null ? MongoCredential.createMongoX509Credential() : MongoCredential.createMongoX509Credential(user);
      case PLAIN:
        return MongoCredential.createPlainCredential(user, source == null ? "$external" : source,
            password == null ? new char[0] : password);
      case GSSAPI:
        return MongoCredential.createGSSAPICredential(user);
      case MONGODB_AWS:
        return MongoCredential.createAwsCredential(user, password);
      default:
        throw new IllegalArgumentException("unsupported auth-mechanism " + mechanism);
    }
  }

  /** An SSL context trusting the CA file's certificates and/or presenting the keystore's client certificate. */
  static SSLContext sslContext(String caFile, String keystore, String keystorePassword) {
    try {
      TrustManagerFactory tmf = null;
      if (caFile != null) {
        KeyStore trust = KeyStore.getInstance(KeyStore.getDefaultType());
        trust.load(null, null);
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        int i = 0;
        try (InputStream in = Files.newInputStream(Paths.get(caFile))) {
          for (Certificate c : cf.generateCertificates(in)) {
            trust.setCertificateEntry("ca-" + i++, c);
          }
        }
        if (i == 0) {
          throw new IllegalArgumentException("no certificates in " + caFile);
        }
        tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(trust);
      }
      KeyManagerFactory kmf = null;
      if (keystore != null) {
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(Paths.get(keystore))) {
          keys.load(in, keystorePassword.toCharArray());
        }
        kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(keys, keystorePassword.toCharArray());
      }
      SSLContext context = SSLContext.getInstance("TLS");
      context.init(kmf == null ? null : kmf.getKeyManagers(), tmf == null ? null : tmf.getTrustManagers(), null);
      return context;
    } catch (IOException | GeneralSecurityException e) {
      throw new IllegalArgumentException("cannot set up TLS: " + e.getMessage(), e);
    }
  }

  private static WriteConcern writeConcern(DatabaseConnectionInfo info) {
    return writeConcern(info.getOption("write-concern"), info.getOption("journal"));
  }

  /** A write concern from {@code w} ({@code majority}, a number, a tag set name) and {@code journal}; null if neither. */
  public static WriteConcern writeConcern(String w, String journal) {
    if (w == null && journal == null) {
      return null;
    }
    WriteConcern wc = WriteConcern.ACKNOWLEDGED;
    if (w != null) {
      wc = w.trim().matches("\\d+") ? new WriteConcern(Integer.parseInt(w.trim())) : new WriteConcern(w.trim());
    }
    if (journal != null) {
      wc = wc.withJournal(XmlUtils.parseBoolean(journal, false));
    }
    return wc;
  }

  static String databaseName(DatabaseConnectionInfo info) {
    if (info.getDatabase() != null && !info.getDatabase().isEmpty()) {
      return info.getDatabase();
    }
    if (info.getUri() != null) {
      String fromUri = new ConnectionString(info.getUri()).getDatabase();
      if (fromUri != null && !fromUri.isEmpty()) {
        return fromUri;
      }
    }
    return DEFAULT_DATABASE;
  }

  /** The open client; MongoDB testers use it for sessions and transactions. */
  public MongoClient client() {
    if (client == null) {
      throw new IllegalStateException("MongoDB adapter is not open");
    }
    return client;
  }

  /** The open database. */
  public MongoDatabase database() {
    if (database == null) {
      throw new IllegalStateException("MongoDB adapter is not open");
    }
    return database;
  }

  /** The collection for a target, creating the key index on first use if needed. */
  public MongoCollection<Document> collection(Target target) {
    if (target == null) {
      throw new IllegalArgumentException("no target given");
    }
    MongoCollection<Document> c = database().getCollection(target.getName());
    String key = target.getKeyField();
    if (!key.equals("_id") && !keyIndexed.contains(target.getName())) {
      if (XmlUtils.parseBoolean(target.getOption("key-index", "true"), true)) {
        c.createIndex(new Document(key, 1), new IndexOptions().unique(true));
      }
      keyIndexed.add(target.getName());
    }
    return c;
  }

  /** A filter matching the record with this key. */
  static Bson byKey(Target target, Object key) {
    return Filters.eq(target.getKeyField(), MongoValues.toBson(key));
  }

  @Override
  public boolean ping() {
    try {
      database().runCommand(new Document("ping", 1));
      return true;
    } catch (RuntimeException e) {
      return false;
    }
  }

  private static final double MB = 1024 * 1024;

  /**
   * From {@code serverStatus}: connections, queued and active operations,
   * WiredTiger cache, resident memory, and counters of operations, documents
   * and network traffic. Needs the {@code serverStatus} action (the
   * {@code clusterMonitor} role); Atlas's free tier does not allow it.
   */
  @Override
  public ServerSample serverMetrics() throws DatabaseException {
    Document st;
    try {
      st = client().getDatabase("admin").runCommand(new Document("serverStatus", 1));
    } catch (MongoCommandException e) {
      // its own words, without the full response the message goes on with
      throw new DatabaseException(classify(e), "serverStatus: " + e.getErrorMessage(), e);
    }
    return new ServerSample()
        .gauge("connections.current", num(st, "connections", "current"))
        .gauge("connections.active", num(st, "connections", "active"))
        .gauge("queued.readers", num(st, "globalLock", "currentQueue", "readers"))
        .gauge("queued.writers", num(st, "globalLock", "currentQueue", "writers"))
        .gauge("cache MB.used", scaled(num(st, "wiredTiger", "cache", "bytes currently in the cache"), MB))
        .gauge("cache MB.dirty", scaled(num(st, "wiredTiger", "cache", "tracked dirty bytes in the cache"), MB))
        .gauge("memory MB.resident", num(st, "mem", "resident"))
        .counter("operations.reads", sum(num(st, "opcounters", "query"), num(st, "opcounters", "getmore")))
        .counter("operations.writes", sum(num(st, "opcounters", "insert"), num(st, "opcounters", "update"),
            num(st, "opcounters", "delete")))
        .counter("operations.commands", num(st, "opcounters", "command"))
        .counter("documents.returned", num(st, "metrics", "document", "returned"))
        .counter("documents.written", sum(num(st, "metrics", "document", "inserted"),
            num(st, "metrics", "document", "updated"), num(st, "metrics", "document", "deleted")))
        .counter("network MB.in", scaled(num(st, "network", "bytesIn"), MB))
        .counter("network MB.out", scaled(num(st, "network", "bytesOut"), MB));
  }

  /** The number at {@code path} in {@code doc}, or null. */
  static Number num(Document doc, String... path) {
    Object v = doc;
    for (String key : path) {
      if (!(v instanceof Document)) {
        return null;
      }
      v = ((Document) v).get(key);
    }
    return v instanceof Number ? (Number) v : null;
  }

  private static Number scaled(Number n, double divisor) {
    return n == null ? null : n.doubleValue() / divisor;
  }

  /** The sum of those present, or null if none is. */
  private static Number sum(Number... values) {
    Double total = null;
    for (Number n : values) {
      if (n != null) {
        total = (total == null ? 0 : total) + n.doubleValue();
      }
    }
    return total;
  }

  @Override
  public void insert(Target target, Map<String, Object> record) {
    collection(target).insertOne(MongoValues.toDocument(record));
  }

  @Override
  public int insertBatch(Target target, List<Map<String, Object>> records) {
    if (records.isEmpty()) {
      return 0;
    }
    List<Document> docs = new ArrayList<>(records.size());
    for (Map<String, Object> r : records) {
      docs.add(MongoValues.toDocument(r));
    }
    boolean ordered = XmlUtils.parseBoolean(target.getOption("ordered", "true"), true);
    InsertManyResult result = collection(target).insertMany(docs, new InsertManyOptions().ordered(ordered));
    return result.getInsertedIds().size();
  }

  @Override
  public Map<String, Object> read(Target target, Object key) {
    return MongoValues.toRecord(collection(target).find(byKey(target, key)).first());
  }

  @Override
  public boolean update(Target target, Object key, Map<String, Object> changes) {
    if (changes.isEmpty()) {
      return collection(target).countDocuments(byKey(target, key)) > 0;
    }
    List<Bson> sets = new ArrayList<>(changes.size());
    for (Map.Entry<String, Object> e : changes.entrySet()) {
      sets.add(Updates.set(e.getKey(), MongoValues.toBson(e.getValue())));
    }
    return collection(target).updateOne(byKey(target, key), Updates.combine(sets)).getMatchedCount() > 0;
  }

  @Override
  public boolean delete(Target target, Object key) {
    return collection(target).deleteOne(byKey(target, key)).getDeletedCount() > 0;
  }

  @Override
  public long query(Target target, String query, Map<String, Object> params) {
    return MongoQueryRunner.run(collection(target), null, parseQuery(query), params, MongoQueryRunner.Options.DEFAULT);
  }

  /** The parsed query, cached (bounded, since text with generated tokens differs every time). */
  MongoQuery parseQuery(String text) {
    MongoQuery q = queries.get(text);
    if (q == null) {
      q = MongoQuery.parse(text);
      if (queries.size() < MAX_CACHED_QUERIES) {
        queries.put(text, q);
      }
    }
    return q;
  }

  @Override
  public String execute(Target target, String command) {
    String text = command.trim();
    int space = text.indexOf(' ');
    String verb = (space < 0 ? text : text.substring(0, space)).toLowerCase(Locale.ROOT);
    String arg = space < 0 ? "" : text.substring(space + 1).trim();
    switch (verb) {
      case "ping": {
        long start = System.nanoTime();
        database().runCommand(new Document("ping", 1)); // throws, so a failed setup stops here
        return String.format("ping ok (round trip %.1f ms)", (System.nanoTime() - start) / 1e6);
      }
      case "drop-database":
        database().drop();
        keyIndexed.clear();
        return "dropped database " + database().getName();
      case "command":
        return "command result " + database().runCommand(parseJson(arg, command)).toJson();
      default:
        break;
    }
    if (target == null) {
      throw new IllegalArgumentException("command '" + command + "' needs a <target>");
    }
    MongoCollection<Document> raw = database().getCollection(target.getName());
    switch (verb) {
      case "create":
        try {
          database().createCollection(target.getName());
        } catch (MongoCommandException e) {
          if (e.getErrorCode() != NAMESPACE_EXISTS) {
            throw e;
          }
          return target.getName() + " already exists";
        }
        keyIndexed.remove(target.getName());
        collection(target);
        return "created " + target.getName();
      case "drop":
        raw.drop();
        keyIndexed.remove(target.getName());
        return "dropped " + target.getName();
      case "clear":
        return "cleared " + collection(target).deleteMany(new Document()).getDeletedCount()
            + " documents from " + target.getName();
      case "count":
        return target.getName() + " has " + raw.countDocuments() + " documents";
      case "index":
      case "unique-index": {
        Document keys = parseJson(arg, command);
        String name = raw.createIndex(keys, new IndexOptions().unique(verb.equals("unique-index")));
        return "created index " + name + " on " + target.getName();
      }
      case "drop-indexes":
        raw.dropIndexes();
        keyIndexed.remove(target.getName());
        return "dropped indexes on " + target.getName();
      case "search-index":
      case "vector-index": {
        String[] nameAndJson = nameAndRest(arg, command);
        SearchIndexType type = verb.equals("vector-index") ? SearchIndexType.vectorSearch() : SearchIndexType.search();
        raw.createSearchIndexes(java.util.Collections.singletonList(
            new SearchIndexModel(nameAndJson[0], parseJson(nameAndJson[1], command), type)));
        return "creating " + (verb.equals("vector-index") ? "vector" : "search") + " index " + nameAndJson[0]
            + " on " + target.getName() + " (builds in the background; use wait-search-index)";
      }
      case "wait-search-index": {
        String[] parts = arg.split("\\s+");
        if (arg.isEmpty()) {
          throw new IllegalArgumentException("wait-search-index needs an index name");
        }
        int seconds = parts.length > 1 ? Integer.parseInt(parts[1]) : 300;
        return waitForSearchIndex(raw, parts[0], seconds);
      }
      case "drop-search-index":
        if (arg.isEmpty()) {
          throw new IllegalArgumentException("drop-search-index needs an index name");
        }
        raw.dropSearchIndex(arg);
        return "dropping search index " + arg + " on " + target.getName();
      default:
        throw new IllegalArgumentException("unknown command '" + command + "' (MongoDB adapter supports create, drop,"
            + " clear, count, drop-database, index {json}, unique-index {json}, drop-indexes, ping, command {json},"
            + " search-index name {json}, vector-index name {json}, wait-search-index name [seconds],"
            + " drop-search-index name)");
    }
  }

  /** Waits until an Atlas Search or Vector Search index can be queried. */
  private static String waitForSearchIndex(MongoCollection<Document> c, String name, int seconds) {
    long deadline = System.currentTimeMillis() + seconds * 1000L;
    String status = "not found";
    while (System.currentTimeMillis() < deadline) {
      Document index = c.listSearchIndexes().name(name).first();
      if (index != null) {
        status = String.valueOf(index.get("status"));
        if (Boolean.TRUE.equals(index.getBoolean("queryable"))) {
          return "search index " + name + " is ready (" + status + ")";
        }
        if ("FAILED".equals(status)) {
          throw new IllegalStateException("search index " + name + " failed to build: " + index.toJson());
        }
      }
      try {
        Thread.sleep(2000);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException("interrupted waiting for search index " + name, e);
      }
    }
    throw new IllegalStateException("search index " + name + " was not ready after " + seconds + "s (status " + status + ")");
  }

  private static String[] nameAndRest(String arg, String command) {
    int space = arg.indexOf(' ');
    if (space < 0) {
      throw new IllegalArgumentException("command '" + command + "' needs an index name and a JSON definition");
    }
    return new String[] {arg.substring(0, space), arg.substring(space + 1).trim()};
  }

  private static Document parseJson(String json, String command) {
    if (json.isEmpty()) {
      throw new IllegalArgumentException("command '" + command + "' needs a JSON document");
    }
    try {
      return Document.parse(json);
    } catch (RuntimeException e) {
      throw new IllegalArgumentException("command '" + command + "': invalid JSON (" + e.getMessage() + ")", e);
    }
  }

  @Override
  public List<Map<String, Object>> sample(Target target, int max) {
    List<Map<String, Object>> out = new ArrayList<>();
    List<Bson> pipeline = new ArrayList<>();
    pipeline.add(Aggregates.sample(Math.max(1, max)));
    for (Document d : collection(target).aggregate(pipeline)) {
      out.add(MongoValues.toRecord(d));
    }
    return out;
  }

  @Override
  public QueryDialect queryDialect() {
    return new MongoQueryDialect();
  }

  @Override
  public ConnectionMode preferredConnectionMode() {
    return ConnectionMode.SHARED;
  }

  @Override
  public String defaultKeyField() {
    return "_id";
  }

  @Override
  public boolean reconnectsAutomatically() {
    return true;
  }

  @Override
  public ErrorCategory classify(Throwable t) {
    return MongoErrors.classify(t);
  }

  @Override
  public boolean isThreadSafe() {
    return true;
  }

  @Override
  public void close() {
    MongoClient c = client;
    client = null;
    database = null;
    if (c != null) {
      try {
        c.close();
      } catch (RuntimeException ignored) {
        // closing must not throw
      }
    }
  }
}
