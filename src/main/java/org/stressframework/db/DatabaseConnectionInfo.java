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

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.w3c.dom.Element;

import org.stressframework.connection.ConnectionInfo;
import org.stressframework.util.PathExpander;
import org.stressframework.util.XmlUtils;

/**
 * Database-neutral connection settings. Adapters read what they need from
 * here and never parse configuration themselves.
 *
 * <p>Settings come from a server in {@code connectInfo.xml}, then from an
 * optional {@code <connection>} element in the test file, which overrides
 * them field by field:
 *
 * <pre>
 * &lt;connection&gt;
 *   &lt;uri&gt;mongodb://db1:27017,db2:27017/?replicaSet=rs0&lt;/uri&gt;  &lt;!-- or host/port, or hosts --&gt;
 *   &lt;hosts&gt;db1:27017,db2:27017&lt;/hosts&gt;
 *   &lt;username&gt;stress&lt;/username&gt;
 *   &lt;password&gt;${DB_PASSWORD}&lt;/password&gt;
 *   &lt;database&gt;shop&lt;/database&gt;
 *   &lt;connect-timeout&gt;5000&lt;/connect-timeout&gt;   &lt;!-- ms --&gt;
 *   &lt;timeout&gt;10000&lt;/timeout&gt;                   &lt;!-- per-operation, ms --&gt;
 *   &lt;tls&gt;true&lt;/tls&gt;
 *   &lt;options&gt;&lt;option name="maxPoolSize"&gt;50&lt;/option&gt;&lt;/options&gt;
 * &lt;/connection&gt;
 * </pre>
 * Any other element is kept as an option. Values may use {@code ${VAR}}
 * (system property or environment variable), which keeps passwords out of
 * test files. {@link #toString()} masks the password.
 */
public final class DatabaseConnectionInfo {

  private final String uri;
  private final List<String> hosts;
  private final String username;
  private final String password;
  private final String database;
  private final int connectTimeoutMillis;
  private final int operationTimeoutMillis;
  private final boolean tls;
  private final Map<String, String> options;

  private DatabaseConnectionInfo(Builder b) {
    this.uri = b.uri;
    this.hosts = Collections.unmodifiableList(new ArrayList<>(b.hosts));
    this.username = b.username;
    this.password = b.password;
    this.database = b.database;
    this.connectTimeoutMillis = b.connectTimeoutMillis;
    this.operationTimeoutMillis = b.operationTimeoutMillis;
    this.tls = b.tls;
    this.options = Collections.unmodifiableMap(new LinkedHashMap<>(b.options));
  }

  public static Builder builder() {
    return new Builder();
  }

  /** A builder starting from a server entry of {@code connectInfo.xml}. */
  public static Builder builder(ConnectionInfo info) {
    Builder b = new Builder();
    if (info == null) {
      return b;
    }
    if (info.getHost() != null) {
      b.hosts.add(info.getPort() > 0 ? info.getHost() + ":" + info.getPort() : info.getHost());
    }
    b.username = info.getUsername();
    b.password = info.getPassword();
    b.database = info.getDatabase();
    for (Map.Entry<String, String> e : info.getProperties().entrySet()) {
      b.set(e.getKey(), e.getValue());
    }
    return b;
  }

  /** The connection string, if one was given (adapters may prefer it to hosts). */
  public String getUri() {
    return uri;
  }

  /** {@code host} or {@code host:port} entries. */
  public List<String> getHosts() {
    return hosts;
  }

  public String getUsername() {
    return username;
  }

  public String getPassword() {
    return password;
  }

  public String getDatabase() {
    return database;
  }

  /** Connect timeout in ms; 0 means the driver's default. */
  public int getConnectTimeoutMillis() {
    return connectTimeoutMillis;
  }

  /** Per-operation timeout in ms; 0 means the driver's default. */
  public int getOperationTimeoutMillis() {
    return operationTimeoutMillis;
  }

  public boolean isTls() {
    return tls;
  }

  public Map<String, String> getOptions() {
    return options;
  }

  public String getOption(String name) {
    return options.get(name);
  }

  public String getOption(String name, String defaultValue) {
    String v = options.get(name);
    return v == null ? defaultValue : v;
  }

  public int getIntOption(String name, int defaultValue) {
    return XmlUtils.parseInt(options.get(name), defaultValue);
  }

  public double getDoubleOption(String name, double defaultValue) {
    String v = options.get(name);
    try {
      return v == null ? defaultValue : Double.parseDouble(v.trim());
    } catch (NumberFormatException e) {
      return defaultValue;
    }
  }

  /** Identifies the endpoint and credentials; connections with equal keys may be shared. */
  public String sharingKey() {
    return (uri == null ? String.join(",", hosts) : uri) + "|" + username + "|" + database + "|" + options;
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    if (uri != null) {
      sb.append(maskUri(uri));
    } else {
      sb.append(hosts.isEmpty() ? "(no hosts)" : String.join(",", hosts));
    }
    if (database != null) {
      sb.append(" db=").append(database);
    }
    if (username != null) {
      sb.append(" user=").append(username).append(" password=").append(password == null ? "(none)" : "****");
    }
    if (tls) {
      sb.append(" tls");
    }
    return sb.toString();
  }

  /** Hides a password embedded as {@code scheme://user:password@host}. */
  static String maskUri(String uri) {
    return uri.replaceAll("(://[^:/@]+:)[^@]*@", "$1****@");
  }

  /** Builds a {@link DatabaseConnectionInfo}; later settings override earlier ones. */
  public static final class Builder {
    private String uri;
    private final List<String> hosts = new ArrayList<>();
    private String username;
    private String password;
    private String database;
    private int connectTimeoutMillis;
    private int operationTimeoutMillis;
    private boolean tls;
    private final Map<String, String> options = new LinkedHashMap<>();
    private String pendingHost;
    private String pendingPort;

    private Builder() {
    }

    public Builder uri(String v) { uri = v; return this; }
    public Builder username(String v) { username = v; return this; }
    public Builder password(String v) { password = v; return this; }
    public Builder database(String v) { database = v; return this; }
    public Builder connectTimeoutMillis(int v) { connectTimeoutMillis = v; return this; }
    public Builder operationTimeoutMillis(int v) { operationTimeoutMillis = v; return this; }
    public Builder tls(boolean v) { tls = v; return this; }
    public Builder option(String name, String value) { options.put(name, value); return this; }

    /** Replaces the host list. */
    public Builder hosts(List<String> list) {
      hosts.clear();
      hosts.addAll(list);
      return this;
    }

    /** Sets one setting by its XML name; unknown names become options. */
    public Builder set(String name, String value) {
      switch (name.toLowerCase(Locale.ROOT)) {
        case "uri": case "url": case "connection-string": uri = value; break;
        case "hosts": hosts(splitHosts(value)); break;
        case "host": pendingHost = value; break;
        case "port": pendingPort = value; break;
        case "username": case "user": username = value; break;
        case "password": password = value; break;
        case "database": case "db": database = value; break;
        case "connect-timeout": connectTimeoutMillis = XmlUtils.parseInt(value, connectTimeoutMillis); break;
        case "timeout": case "operation-timeout": operationTimeoutMillis = XmlUtils.parseInt(value, operationTimeoutMillis); break;
        case "tls": case "ssl": tls = XmlUtils.parseBoolean(value, false); break;
        default: options.put(name, value); break;
      }
      return this;
    }

    /** Applies a {@code <connection>} element from a test file. */
    public Builder applyOverrides(Element connection) {
      for (Element child : XmlUtils.childElements(connection)) {
        if (child.getTagName().equalsIgnoreCase("options")) {
          for (Element o : XmlUtils.childElements(child, "option")) {
            options.put(o.getAttribute("name"), PathExpander.expand(XmlUtils.getText(o)));
          }
        } else {
          set(child.getTagName(), PathExpander.expand(XmlUtils.getText(child)));
        }
      }
      return this;
    }

    public DatabaseConnectionInfo build() {
      if (pendingHost != null || pendingPort != null) {
        String host = pendingHost;
        if (host == null) {
          host = hosts.isEmpty() ? "localhost" : hosts.get(0).split(":")[0];
        }
        hosts.clear();
        hosts.add(pendingPort == null || pendingPort.isEmpty() ? host : host + ":" + pendingPort);
        pendingHost = null;
        pendingPort = null;
      }
      return new DatabaseConnectionInfo(this);
    }

    private static List<String> splitHosts(String value) {
      List<String> list = new ArrayList<>();
      if (value != null) {
        for (String h : value.split("[,\\s]+")) {
          if (!h.isEmpty()) {
            list.add(h);
          }
        }
      }
      return list;
    }
  }
}
