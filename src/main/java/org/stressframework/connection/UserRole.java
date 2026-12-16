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

import org.w3c.dom.Element;

import org.stressframework.util.XmlUtils;

/**
 * A named role (and optional permission) attached to a test user, for
 * testing systems with role based security.
 *
 * <pre>&lt;role&gt;&lt;name&gt;reader&lt;/name&gt;&lt;permission&gt;read&lt;/permission&gt;&lt;/role&gt;</pre>
 */
public class UserRole {

  protected String roleName;
  protected String rolePermission;

  public UserRole() {
  }

  public UserRole(String roleName) {
    this(roleName, null);
  }

  public UserRole(String roleName, String rolePermission) {
    this.roleName = roleName;
    this.rolePermission = rolePermission;
  }

  public String getRoleName() {
    return roleName;
  }

  public void setRoleName(String roleName) {
    this.roleName = roleName;
  }

  public String getRolePermission() {
    return rolePermission;
  }

  public void setRolePermission(String rolePermission) {
    this.rolePermission = rolePermission;
  }

  public void init(Element element) {
    if (element == null) {
      return;
    }
    roleName = XmlUtils.childText(element, "name");
    rolePermission = XmlUtils.childText(element, "permission");
  }

  @Override
  public String toString() {
    return roleName + (rolePermission != null ? " (" + rolePermission + ")" : "");
  }
}
