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
package org.stressframework.connection;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import org.w3c.dom.Element;

import org.stressframework.util.PathExpander;
import org.stressframework.util.XmlUtils;

/**
 * Where and how to connect to one endpoint of the system under test.
 *
 * <p>Protocol neutral: besides the common fields (host, port, username,
 * password, database, lag) any other simple child element of a
 * {@code <server>} or {@code <replica>} is kept as a property - for example
 * {@code <url>}, {@code <protocol>}, {@code <jdbc-url>} or
 * {@code <timeout>}. Testers read whatever they need via
 * {@link #getProperty(String)}.
 *
 * <pre>
 * &lt;server type="primary"&gt;
 *   &lt;host&gt;localhost&lt;/host&gt;
 *   &lt;port&gt;8080&lt;/port&gt;
 *   &lt;username&gt;user&lt;/username&gt;
 *   &lt;password&gt;secret&lt;/password&gt;
 *   &lt;url&gt;http://localhost:8080/api&lt;/url&gt;
 * &lt;/server&gt;
 * </pre>
 */
public class ConnectionInfo {

  public static final int NO_LAG = Integer.MAX_VALUE;

  private static final String[] STRUCTURAL = {"replica", "replicas", "users", "user"};

  private final String host;
  private final int port;
  private final String username;
  private final String password;
  private final String database;
  private final int lag;
  private final Map<String, String> properties;

  public ConnectionInfo(String host, int port, String username, String password) {
    this(host, port, username, password, null, NO_LAG, null);
  }

  public ConnectionInfo(String host, int port, String username, String password, String database) {
    this(host, port, username, password, database, NO_LAG, null);
  }

  public ConnectionInfo(String host, int port, String username, String password, String database,
                        int lag, Map<String, String> properties) {
    this.host = host;
    this.port = port;
    this.username = username;
    this.password = password;
    this.database = database;
    this.lag = lag;
    this.properties = properties == null
        ? Collections.emptyMap()
        : Collections.unmodifiableMap(new LinkedHashMap<>(properties));
  }

  /** Reads the direct children of a {@code <server>} or {@code <replica>} element. */
  public static ConnectionInfo fromElement(Element element) {
    Map<String, String> props = new LinkedHashMap<>();
    String host = null;
    String username = null;
    String password = null;
    String database = null;
    int port = 0;
    int lag = NO_LAG;

    for (Element child : XmlUtils.childElements(element)) {
      String tag = child.getTagName();
      if (isStructural(tag)) {
        continue;
      }
      String text = PathExpander.expand(XmlUtils.getText(child));
      switch (tag.toLowerCase()) {
        case "host": host = text; break;
        case "port": port = XmlUtils.parseInt(text, 0); break;
        case "username": username = text; break;
        case "password": password = text; break;
        case "database": database = text; break;
        case "lag": lag = XmlUtils.parseInt(text, NO_LAG); break;
        default: props.put(tag, text); break;
      }
    }
    return new ConnectionInfo(host, port, username, password, database, lag, props);
  }

  private static boolean isStructural(String tag) {
    for (String s : STRUCTURAL) {
      if (s.equalsIgnoreCase(tag)) {
        return true;
      }
    }
    return false;
  }

  /** A copy of this info with different credentials (used for multi-user configs). */
  public ConnectionInfo withCredentials(String newUser, String newPassword) {
    return new ConnectionInfo(host, port, newUser, newPassword, database, lag, properties);
  }

  public String getHost() {
    return host;
  }

  public int getPort() {
    return port;
  }

  /** Alias for {@link #getUsername()}. */
  public String getUser() {
    return username;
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

  public int getLag() {
    return lag;
  }

  /** Any non-standard element configured for this endpoint, or null. */
  public String getProperty(String name) {
    return properties.get(name);
  }

  public String getProperty(String name, String defaultValue) {
    return properties.getOrDefault(name, defaultValue);
  }

  public Map<String, String> getProperties() {
    return properties;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (!(o instanceof ConnectionInfo)) {
      return false;
    }
    ConnectionInfo that = (ConnectionInfo) o;
    return port == that.port
        && lag == that.lag
        && equalsIgnoreCase(host, that.host)
        && equalsIgnoreCase(username, that.username)
        && Objects.equals(password, that.password)
        && equalsIgnoreCase(database, that.database)
        && properties.equals(that.properties);
  }

  private static boolean equalsIgnoreCase(String a, String b) {
    return a == null ? b == null : a.equalsIgnoreCase(b);
  }

  @Override
  public int hashCode() {
    return Objects.hash(host == null ? null : host.toLowerCase(), port,
        username == null ? null : username.toLowerCase(), lag);
  }

  /** Human readable form; the password is masked. */
  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("Host = ").append(host).append('\n');
    sb.append("Port = ").append(port).append('\n');
    sb.append("User = ").append(username).append('\n');
    sb.append("Password = ").append(password == null ? "null" : "********").append('\n');
    if (database != null) {
      sb.append("Database = ").append(database).append('\n');
    }
    if (lag != NO_LAG) {
      sb.append("Lag = ").append(lag).append('\n');
    }
    for (Map.Entry<String, String> e : properties.entrySet()) {
      sb.append(e.getKey()).append(" = ").append(e.getValue()).append('\n');
    }
    return sb.toString();
  }
}
