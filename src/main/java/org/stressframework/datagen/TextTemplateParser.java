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
package org.stressframework.datagen;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Generates any text format - JSON, CSV, SQL, HTTP bodies, ... - from a
 * template containing delimited tokens:
 *
 * <pre>
 * {"id": "${NNNNNNNN}", "name": "${__NAME__}", "email": "${__EMAIL__}"}
 * INSERT INTO orders VALUES ('${AAA-NNNN}', ${__QUANTITY__});
 * </pre>
 *
 * The text between the delimiters is looked up as a field token and, failing
 * that, expanded as an A/a/N pattern. Delimiters default to {@code ${ }} and
 * can be changed. An unknown token that is not a pattern is left as written.
 */
public class TextTemplateParser extends AbstractTemplateParser {

  private String open = "${";
  private String close = "}";

  public TextTemplateParser() {
    super();
  }

  public TextTemplateParser(ParseFieldManager fieldManager) {
    super(fieldManager);
  }

  public void setDelimiters(String open, String close) {
    if (open == null || open.isEmpty() || close == null || close.isEmpty()) {
      throw new IllegalArgumentException("delimiters must not be empty");
    }
    this.open = open;
    this.close = close;
  }

  /** Generates one document from an in-memory template. */
  public String parseString(String template) {
    startDocument();
    return substitute(template);
  }

  private String substitute(String template) {
    StringBuilder out = new StringBuilder(template.length() + 64);
    int pos = 0;
    while (true) {
      int start = template.indexOf(open, pos);
      if (start < 0) {
        break;
      }
      int end = template.indexOf(close, start + open.length());
      if (end < 0) {
        break;
      }
      out.append(template, pos, start);
      String token = template.substring(start + open.length(), end);
      String value = parseField(token);
      if (value.equals(token) && fieldManager.getParseField(token) == null) {
        out.append(open).append(token).append(close); // unknown - leave as written
      } else {
        out.append(value);
      }
      pos = end + close.length();
    }
    out.append(template.substring(pos));
    return out.toString();
  }

  @Override
  public void parseTemplate(InputStream template, OutputStream output) throws TemplateParserException {
    try {
      ByteArrayOutputStream buf = new ByteArrayOutputStream();
      template.transferTo(buf);
      output.write(parseString(new String(buf.toByteArray(), StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8));
      output.flush();
    } catch (IOException e) {
      throw new TemplateParserException("unable to generate document: " + e.getMessage(), e);
    }
  }

  /** usage: TextTemplateParser fieldConfig.xml template.txt [count] */
  public static void main(String[] args) throws Exception {
    if (args.length < 2) {
      System.err.println("usage: TextTemplateParser fieldConfig.xml template [count]");
      System.exit(1);
    }
    TextTemplateParser parser = new TextTemplateParser();
    parser.loadFieldConfig(args[0]);
    int count = args.length > 2 ? Integer.parseInt(args[2]) : 1;
    for (int i = 0; i < count; i++) {
      System.out.println(parser.generate(args[1]));
    }
  }
}
