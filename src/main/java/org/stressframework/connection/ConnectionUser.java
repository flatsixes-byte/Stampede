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
 * One test user from a {@code <users>} block of the connection file.
 *
 * <pre>
 * &lt;user&gt;
 *   &lt;username&gt;alice&lt;/username&gt;
 *   &lt;password&gt;secret&lt;/password&gt;
 *   &lt;roles&gt;&lt;role&gt;&lt;name&gt;reader&lt;/name&gt;&lt;/role&gt;&lt;/roles&gt;
 * &lt;/user&gt;
 * </pre>
 */
public class ConnectionUser {

  protected String username;
  protected String password;
  protected final List<UserRole> roles = new ArrayList<>();

  public ConnectionUser() {
  }

  public ConnectionUser(String username) {
    this.username = username;
  }

  public ConnectionUser(String username, String password) {
    this.username = username;
    this.password = password;
  }

  public String getUserName() {
    return username;
  }

  public void setUserName(String username) {
    this.username = username;
  }

  public String getPassword() {
    return password;
  }

  public void setPassword(String password) {
    this.password = password;
  }

  public List<UserRole> getRoles() {
    return Collections.unmodifiableList(roles);
  }

  public void addRole(UserRole role) {
    if (role != null) {
      roles.add(role);
    }
  }

  public boolean hasRole(String roleName) {
    for (UserRole r : roles) {
      if (r.getRoleName() != null && r.getRoleName().equalsIgnoreCase(roleName)) {
        return true;
      }
    }
    return false;
  }

  public void init(Element element) {
    if (element == null) {
      return;
    }
    username = XmlUtils.childText(element, "username");
    password = XmlUtils.childText(element, "password");
    for (Element rolesElement : XmlUtils.childElements(element, "roles")) {
      for (Element roleElement : XmlUtils.childElements(rolesElement, "role")) {
        UserRole role = new UserRole();
        role.init(roleElement);
        roles.add(role);
      }
    }
  }

  /** The password is masked. */
  @Override
  public String toString() {
    return username + " roles=" + roles;
  }
}
