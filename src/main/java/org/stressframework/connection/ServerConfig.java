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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.w3c.dom.Element;

import org.stressframework.util.XmlUtils;

/**
 * A configured server: its own connection info plus any replicas that hold
 * copies of its data. Replicas are used by validators that check that
 * writes made against the server become visible on every copy.
 *
 * <p>The optional {@code type} attribute (e.g. {@code primary},
 * {@code master}, {@code replica}) is preserved for testers to interpret.
 */
public class ServerConfig {

  private final String type;
  private final ConnectionInfo info;
  private final List<ConnectionInfo> replicas;

  public ServerConfig(ConnectionInfo info) {
    this(null, info, null);
  }

  public ServerConfig(String type, ConnectionInfo info, List<ConnectionInfo> replicas) {
    this.type = type;
    this.info = info;
    this.replicas = replicas == null
        ? Collections.emptyList()
        : Collections.unmodifiableList(new ArrayList<>(replicas));
  }

  /** Parses a {@code <server>} element and its {@code <replica>} children. */
  public static ServerConfig fromElement(Element serverElement) {
    return new ServerConfig(typeOf(serverElement),
        ConnectionInfo.fromElement(serverElement), parseReplicas(serverElement));
  }

  static String typeOf(Element serverElement) {
    String type = serverElement.getAttribute("type");
    return type == null || type.isEmpty() ? null : type;
  }

  /** Replicas may appear directly under the server or inside a {@code <replicas>} wrapper. */
  static List<ConnectionInfo> parseReplicas(Element serverElement) {
    List<ConnectionInfo> result = new ArrayList<>();
    for (Element r : XmlUtils.childElements(serverElement, "replica")) {
      result.add(ConnectionInfo.fromElement(r));
    }
    for (Element wrapper : XmlUtils.childElements(serverElement, "replicas")) {
      for (Element r : XmlUtils.childElements(wrapper, "replica")) {
        result.add(ConnectionInfo.fromElement(r));
      }
    }
    return result;
  }

  public String getType() {
    return type;
  }

  public ConnectionInfo getInfo() {
    return info;
  }

  public List<ConnectionInfo> getReplicas() {
    return replicas;
  }

  public boolean hasReplicas() {
    return !replicas.isEmpty();
  }

  @Override
  public String toString() {
    StringBuilder sb = new StringBuilder();
    sb.append("server").append(type == null ? "" : " (" + type + ")").append(":\n").append(info);
    for (int i = 0; i < replicas.size(); i++) {
      sb.append("replica ").append(i).append(":\n").append(replicas.get(i));
    }
    return sb.toString();
  }
}
