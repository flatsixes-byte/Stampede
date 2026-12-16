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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import org.w3c.dom.Element;

import org.stressframework.connection.ConnectionData;
import org.stressframework.connection.ConnectionInfo;
import org.stressframework.connection.ServerConfig;
import org.stressframework.core.IterativeStressTester;
import org.stressframework.datagen.TextTemplateParser;
import org.stressframework.util.XmlUtils;

/**
 * Drives an HTTP endpoint.
 *
 * <pre>
 * &lt;parameters&gt;
 *   &lt;param name="url"&gt;http://localhost:8080/api/orders?id=${NNNNNN}&lt;/param&gt;
 *   &lt;param name="method"&gt;POST&lt;/param&gt;                 &lt;!-- default GET --&gt;
 *   &lt;param name="expected-status"&gt;201&lt;/param&gt;         &lt;!-- default: any 2xx --&gt;
 *   &lt;param name="expected-body"&gt;"ok"&lt;/param&gt;          &lt;!-- optional substring --&gt;
 *   &lt;param name="body-template"&gt;templates/order.json&lt;/param&gt;
 *   &lt;param name="field-config"&gt;templates/fields.xml&lt;/param&gt;
 *   &lt;param name="content-type"&gt;application/json&lt;/param&gt;
 *   &lt;param name="timeout-ms"&gt;10000&lt;/param&gt;
 * &lt;/parameters&gt;
 * &lt;headers&gt;&lt;header name="X-Api-Key"&gt;abc&lt;/header&gt;&lt;/headers&gt;
 * </pre>
 *
 * If no {@code url} parameter is given, the {@code <url>} property of a
 * server in the connection file is used. Credentials from the connection
 * file are sent as HTTP basic auth when {@code basic-auth} is true.
 * The URL and body may contain {@code ${token}} placeholders, filled in
 * fresh for every request by a {@link TextTemplateParser}.
 */
public class HttpTester extends IterativeStressTester {

  public static final String TEST_TYPE = "HttpTester";
  public static final String USER_AGENT = "Stampede";

  private HttpClient client;
  private TextTemplateParser templates;
  private String url;
  private String method;
  private String bodyTemplate;
  private String contentType;
  private int expectedStatus;
  private String expectedBody;
  private Duration timeout;
  private String authHeader;
  private final Map<String, String> headers = new LinkedHashMap<>();

  @Override
  public String getTestType() {
    return TEST_TYPE;
  }

  @Override
  protected void setUp() throws Exception {
    ConnectionInfo server = pickServer();
    url = testData.getParameter("url");
    if (url == null && server != null) {
      url = server.getProperty("url");
    }
    if (url == null) {
      throw new IllegalArgumentException("HttpTester needs a url parameter or a <url> in the connection file");
    }
    method = testData.getParameter("method", "GET").toUpperCase();
    contentType = testData.getParameter("content-type", "application/json");
    expectedStatus = testData.getIntParameter("expected-status", 0);
    expectedBody = testData.getParameter("expected-body");
    int timeoutMs = testData.getIntParameter("timeout-ms", 0);
    if (timeoutMs <= 0) {
      timeoutMs = testData.getRandomRequestTimeLimit();
    }
    timeout = Duration.ofMillis(timeoutMs > 0 ? timeoutMs : 30_000);

    templates = new TextTemplateParser();
    String fieldConfig = testData.getParameter("field-config");
    if (fieldConfig != null) {
      templates.loadFieldConfig(fieldConfig);
    }
    String bodyFile = testData.getParameter("body-template");
    bodyTemplate = bodyFile != null
        ? new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(bodyFile)), StandardCharsets.UTF_8)
        : testData.getParameter("body");

    for (Element h : testData.getElements("headers")) {
      for (Element header : XmlUtils.childElements(h, "header")) {
        headers.put(header.getAttribute("name"), XmlUtils.getText(header));
      }
    }
    if (server != null && testData.getBooleanParameter("basic-auth", false) && server.getUsername() != null) {
      String creds = server.getUsername() + ":" + (server.getPassword() == null ? "" : server.getPassword());
      authHeader = "Basic " + Base64.getEncoder().encodeToString(creds.getBytes(StandardCharsets.UTF_8));
    }

    client = HttpClient.newBuilder()
        .connectTimeout(timeout)
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build();
    message("HttpTester " + method + " " + url);
  }

  /** Spreads threads over the configured servers/users, round-robin by user. */
  private ConnectionInfo pickServer() {
    ConnectionData data = getConnectionData();
    if (data == null || data.getServerCount() == 0) {
      return null;
    }
    String user = data.getNextUser();
    ServerConfig s = user == null ? data.getRandomServer() : data.getRandomServerForUser(user);
    return s == null ? data.getPrimaryServer().getInfo() : s.getInfo();
  }

  @Override
  protected boolean runIteration(long iteration) throws Exception {
    String target = templates.parseString(url);
    HttpRequest.BodyPublisher body = bodyTemplate == null
        ? HttpRequest.BodyPublishers.noBody()
        : HttpRequest.BodyPublishers.ofString(templates.parseString(bodyTemplate));

    HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(target))
        .timeout(timeout)
        .header("User-Agent", USER_AGENT)
        .method(method, body);
    if (bodyTemplate != null) {
      request.header("Content-Type", contentType);
    }
    if (authHeader != null) {
      request.header("Authorization", authHeader);
    }
    headers.forEach(request::header);

    HttpResponse<String> response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    int status = response.statusCode();
    boolean statusOk = expectedStatus > 0 ? status == expectedStatus : status >= 200 && status < 300;
    boolean bodyOk = expectedBody == null || response.body().contains(expectedBody);
    if (!statusOk || !bodyOk) {
      message("unexpected response " + status + " from " + target);
    }
    return statusOk && bodyOk;
  }
}
