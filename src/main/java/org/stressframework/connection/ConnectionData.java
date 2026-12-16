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

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import org.stressframework.util.XmlUtils;

/**
 * Everything read from a connection file ({@code connectInfo.xml}): the
 * servers to test and the pool of test users.
 *
 * <pre>
 * &lt;connectinfo&gt;
 *   &lt;!-- one endpoint, one set of credentials --&gt;
 *   &lt;server type="primary"&gt;
 *     &lt;host&gt;localhost&lt;/host&gt;&lt;port&gt;8080&lt;/port&gt;
 *     &lt;username&gt;admin&lt;/username&gt;&lt;password&gt;admin&lt;/password&gt;
 *     &lt;replica&gt;&lt;host&gt;replica1&lt;/host&gt;&lt;port&gt;8080&lt;/port&gt;...&lt;/replica&gt;
 *   &lt;/server&gt;
 *
 *   &lt;!-- one endpoint, many users: expands to one ServerConfig per user --&gt;
 *   &lt;server&gt;
 *     &lt;host&gt;localhost&lt;/host&gt;&lt;port&gt;8080&lt;/port&gt;
 *     &lt;users&gt;
 *       &lt;user&gt;&lt;username&gt;u1&lt;/username&gt;&lt;password&gt;p1&lt;/password&gt;&lt;/user&gt;
 *       &lt;user&gt;&lt;username&gt;u2&lt;/username&gt;&lt;password&gt;p2&lt;/password&gt;&lt;/user&gt;
 *     &lt;/users&gt;
 *   &lt;/server&gt;
 * &lt;/connectinfo&gt;
 * </pre>
 *
 * The list position of each server is stable, so testers can index
 * per-server sessions by it.
 */
public class ConnectionData {

  private final List<ServerConfig> servers = new ArrayList<>();
  private final List<ConnectionUser> users = new ArrayList<>();
  private final AtomicInteger nextUser = new AtomicInteger(0);

  /** A single server, no user pool. */
  public ConnectionData(ConnectionInfo info) {
    servers.add(new ServerConfig(info));
  }

  public ConnectionData(List<ServerConfig> servers, List<ConnectionUser> users) {
    if (servers != null) {
      this.servers.addAll(servers);
    }
    if (users != null) {
      this.users.addAll(users);
    }
  }

  public ConnectionData(String fileName) throws IOException {
    Document doc = XmlUtils.parse(fileName);
    NodeList serverNodes = doc.getDocumentElement().getElementsByTagName("server");
    for (int i = 0; i < serverNodes.getLength(); i++) {
      Element serverElement = (Element) serverNodes.item(i);
      Element usersElement = XmlUtils.firstChild(serverElement, "users");
      if (usersElement == null) {
        servers.add(ServerConfig.fromElement(serverElement));
        continue;
      }

      ConnectionInfo base = ConnectionInfo.fromElement(serverElement);
      if (base.getHost() == null) {
        throw new IOException("invalid connection info in " + fileName + ": server " + i + " has no host");
      }
      String type = ServerConfig.typeOf(serverElement);
      List<ConnectionInfo> replicas = ServerConfig.parseReplicas(serverElement);
      List<Element> userElements = XmlUtils.childElements(usersElement, "user");
      for (int j = 0; j < userElements.size(); j++) {
        ConnectionUser user = new ConnectionUser();
        user.init(userElements.get(j));
        if (user.getUserName() == null) {
          throw new IOException("invalid connection info in " + fileName + ": user " + j + " has no username");
        }
        users.add(user);
        servers.add(new ServerConfig(type, base.withCredentials(user.getUserName(), user.getPassword()), replicas));
      }
    }
  }

  public List<ServerConfig> getServers() {
    return Collections.unmodifiableList(servers);
  }

  public int getServerCount() {
    return servers.size();
  }

  public ServerConfig getServer(int index) {
    return servers.get(index);
  }

  /** The first configured server; most configurations have only one. */
  public ServerConfig getPrimaryServer() {
    return servers.isEmpty() ? null : servers.get(0);
  }

  public ServerConfig getRandomServer() {
    return servers.isEmpty() ? null : servers.get(ThreadLocalRandom.current().nextInt(servers.size()));
  }

  /**
   * Connection info for the server with the given host name, or for the
   * first server when {@code hostName} is null.
   */
  public ConnectionInfo getServerInfo(String hostName) {
    for (ServerConfig s : servers) {
      if (hostName == null || hostName.equalsIgnoreCase(s.getInfo().getHost())) {
        return s.getInfo();
      }
    }
    return null;
  }

  /** All servers configured with the given username. */
  public List<ServerConfig> getServersForUser(String username) {
    List<ServerConfig> result = new ArrayList<>();
    for (ServerConfig s : servers) {
      if (username != null && username.equals(s.getInfo().getUsername())) {
        result.add(s);
      }
    }
    return result;
  }

  /** A random server configured for the user, or null. */
  public ServerConfig getRandomServerForUser(String username) {
    List<ServerConfig> matches = getServersForUser(username);
    return matches.isEmpty() ? null : matches.get(ThreadLocalRandom.current().nextInt(matches.size()));
  }

  public List<ConnectionUser> getUsers() {
    return Collections.unmodifiableList(users);
  }

  public String getRandomUser() {
    if (users.isEmpty()) {
      return null;
    }
    return users.get(ThreadLocalRandom.current().nextInt(users.size())).getUserName();
  }

  /** Hands out users round-robin, so load is spread evenly over the pool. */
  public String getNextUser() {
    if (users.isEmpty()) {
      return null;
    }
    int index = Math.floorMod(nextUser.getAndIncrement(), users.size());
    return users.get(index).getUserName();
  }

  public ConnectionUser getUser(String username) {
    for (ConnectionUser u : users) {
      if (u.getUserName().equalsIgnoreCase(username)) {
        return u;
      }
    }
    return null;
  }

  public String getPasswordForUser(String username) {
    ConnectionUser u = getUser(username);
    return u == null ? null : u.getPassword();
  }

  public boolean replicasExist() {
    for (ServerConfig s : servers) {
      if (s.hasReplicas()) {
        return true;
      }
    }
    return false;
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    for (ServerConfig s : servers) {
      sb.append(s);
    }
    if (!users.isEmpty()) {
      sb.append("users: ").append(users).append('\n');
    }
    return sb.toString();
  }
}
