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
package org.stressframework.examples;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.w3c.dom.Element;

import org.stressframework.connection.ConnectionData;
import org.stressframework.connection.ConnectionInfo;
import org.stressframework.core.IterativeStressTester;
import org.stressframework.datagen.TextTemplateParser;
import org.stressframework.util.XmlUtils;

/**
 * Runs SQL against any database with a JDBC driver on the classpath.
 * Each iteration executes one statement, chosen round-robin from
 * {@code <statements>}; statements may contain {@code ${token}}
 * placeholders for generated data.
 *
 * <pre>
 * &lt;parameters&gt;
 *   &lt;param name="jdbc-url"&gt;jdbc:postgresql://localhost/test&lt;/param&gt;  &lt;!-- or &lt;jdbc-url&gt; in connectInfo --&gt;
 *   &lt;param name="field-config"&gt;templates/fields.xml&lt;/param&gt;
 * &lt;/parameters&gt;
 * &lt;statements&gt;
 *   &lt;statement&gt;SELECT * FROM orders WHERE id = ${NNNN}&lt;/statement&gt;
 *   &lt;statement&gt;INSERT INTO orders(name) VALUES ('${__NAME__}')&lt;/statement&gt;
 * &lt;/statements&gt;
 * </pre>
 * Credentials come from the parameters {@code username}/{@code password}
 * or from the connection file.
 */
public class JdbcTester extends IterativeStressTester {

  public static final String TEST_TYPE = "JdbcTester";

  private final List<String> statements = new ArrayList<>();
  private TextTemplateParser templates;
  private Connection connection;
  private String jdbcUrl;
  private String username;
  private String password;

  @Override
  public String getTestType() {
    return TEST_TYPE;
  }

  @Override
  public void connect() throws Exception {
    ConnectionData data = getConnectionData();
    ConnectionInfo info = data == null || data.getPrimaryServer() == null ? null : data.getPrimaryServer().getInfo();
    jdbcUrl = testData.getParameter("jdbc-url", info == null ? null : info.getProperty("jdbc-url"));
    username = testData.getParameter("username", info == null ? null : info.getUsername());
    password = testData.getParameter("password", info == null ? null : info.getPassword());
    if (jdbcUrl == null) {
      throw new IllegalArgumentException("JdbcTester needs a jdbc-url parameter or <jdbc-url> in the connection file");
    }
    connection = username == null
        ? DriverManager.getConnection(jdbcUrl)
        : DriverManager.getConnection(jdbcUrl, username, password);
  }

  @Override
  public void disconnect() {
    if (connection != null) {
      try {
        connection.close();
      } catch (SQLException e) {
        // ignore
      }
      connection = null;
    }
  }

  @Override
  protected void setUp() throws Exception {
    for (Element list : testData.getElements("statements")) {
      for (Element s : XmlUtils.childElements(list, "statement")) {
        statements.add(XmlUtils.getText(s));
      }
    }
    String single = testData.getParameter("statement");
    if (single != null) {
      statements.add(single);
    }
    if (statements.isEmpty()) {
      throw new IllegalArgumentException("JdbcTester needs <statements> or a statement parameter");
    }
    templates = new TextTemplateParser();
    templates.setDelimiters("${", "}");
    String fieldConfig = testData.getParameter("field-config");
    if (fieldConfig != null) {
      templates.loadFieldConfig(fieldConfig);
    }
  }

  @Override
  protected boolean runIteration(long iteration) throws SQLException {
    String sql = templates.parseString(statements.get((int) (iteration % statements.size())));
    try (Statement st = connection.createStatement()) {
      int timeoutSecs = testData.getRandomRequestTimeLimit() / 1000;
      if (timeoutSecs > 0) {
        st.setQueryTimeout(timeoutSecs);
      }
      if (st.execute(sql)) {
        try (ResultSet rs = st.getResultSet()) {
          while (rs.next()) {
            // drain the result so the full query cost is measured
          }
        }
      }
    }
    return true;
  }
}
