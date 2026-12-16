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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.stressframework.TestFiles;

class ConnectionDataTest {

  @TempDir
  Path dir;

  @Test
  void parsesServerReplicasAndExtraProperties() throws Exception {
    String file = TestFiles.write(dir, "c.xml",
        "<connectinfo>\n"
            + " <server type='primary'>\n"
            + "  <host>h1</host><port>8000</port><username>admin</username><password>pw</password>\n"
            + "  <database>db</database><url>http://h1:8000/</url>\n"
            + "  <replica><host>r1</host><port>8001</port><username>u</username><password>p</password><lag>5</lag></replica>\n"
            + " </server>\n"
            + "</connectinfo>");
    ConnectionData data = new ConnectionData(file);
    assertEquals(1, data.getServerCount());
    ServerConfig s = data.getPrimaryServer();
    assertEquals("primary", s.getType());
    assertEquals("h1", s.getInfo().getHost());
    assertEquals(8000, s.getInfo().getPort());
    assertEquals("db", s.getInfo().getDatabase());
    assertEquals("http://h1:8000/", s.getInfo().getProperty("url"));
    assertEquals(1, s.getReplicas().size());
    assertEquals("r1", s.getReplicas().get(0).getHost());
    assertEquals(5, s.getReplicas().get(0).getLag());
    assertTrue(data.replicasExist());
    assertFalse(data.toString().contains("pw"), "password must be masked");
  }

  @Test
  void usersBlockExpandsToOneServerPerUserAndRoundRobins() throws Exception {
    String file = TestFiles.write(dir, "c.xml",
        "<connectinfo><server>\n"
            + "  <host>h</host><port>1</port>\n"
            + "  <users>\n"
            + "   <user><username>a</username><password>pa</password><roles><role><name>reader</name></role></roles></user>\n"
            + "   <user><username>b</username><password>pb</password></user>\n"
            + "   <user><username>c</username><password>pc</password></user>\n"
            + "  </users>\n"
            + "</server></connectinfo>");
    ConnectionData data = new ConnectionData(file);
    assertEquals(3, data.getServerCount());
    assertEquals("pb", data.getPasswordForUser("b"));
    assertEquals("b", data.getServersForUser("b").get(0).getInfo().getUsername());
    assertTrue(data.getUser("a").hasRole("reader"));
    // round robin wraps without running off the end of the list
    StringBuilder seq = new StringBuilder();
    for (int i = 0; i < 7; i++) {
      seq.append(data.getNextUser());
    }
    assertEquals("abcabca", seq.toString());
  }
}
