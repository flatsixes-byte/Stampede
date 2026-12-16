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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.stressframework.TestFiles;

class DataGenTest {

  @TempDir
  Path dir;

  private TextTemplateParser parser() throws Exception {
    String config = TestFiles.write(dir, "fields.xml",
        "<config><custom-fields seed='42'>\n"
            + " <custom-field><class>NameField</class><token>__NAME__</token></custom-field>\n"
            + " <custom-field><class>EmailField</class><token>__EMAIL__</token></custom-field>\n"
            + " <custom-field><class>SequenceField</class><token>__ID__</token><start>100</start><format>ID-%05d</format></custom-field>\n"
            + " <custom-field><class>IntegerField</class><token>__QTY__</token><min>1</min><max>3</max></custom-field>\n"
            + " <custom-field><class>WordListField</class><token>__TAGS__</token><min>2</min><max>2</max>\n"
            + "   <separator>,</separator><words><word>x</word><word>y</word></words></custom-field>\n"
            + " <custom-field><class>DateTimeField</class><token>__DATE__</token>\n"
            + "   <field_type>range_explicit</field_type>\n"
            + "   <range_start_time>2020-01-01T00:00:00</range_start_time>\n"
            + "   <range_end_time>2020-01-02T00:00:00</range_end_time>\n"
            + "   <format_string>yyyy-MM-dd'T'HH:mm:ss</format_string></custom-field>\n"
            + " <custom-field><class>YesNoField</class><token>__YN__</token><use_abbreviation>true</use_abbreviation></custom-field>\n"
            + "</custom-fields></config>");
    TextTemplateParser p = new TextTemplateParser();
    p.loadFieldConfig(config);
    return p;
  }

  @Test
  void textTemplateSubstitutesFieldsAndPatterns() throws Exception {
    TextTemplateParser p = parser();
    String out = p.parseString("{\"id\":\"${__ID__}\",\"code\":\"${AAA-NNN}\",\"keep\":\"${unknown}\",\"yn\":\"${__YN__}\"}");
    assertTrue(out.startsWith("{\"id\":\"ID-00100\""), out);
    assertTrue(out.matches(".*\"code\":\"[A-Z]{3}-[0-9]{3}\".*"), out);
    assertTrue(out.contains("\"keep\":\"${unknown}\""), out);
    assertTrue(out.matches(".*\"yn\":\"[YN]\".*"), out);
    assertTrue(p.parseString("${__ID__}").equals("ID-00101"));
  }

  @Test
  void emailIsDerivedFromNameInSameDocument() throws Exception {
    TextTemplateParser p = parser();
    for (int i = 0; i < 20; i++) {
      String[] parts = p.parseString("${__NAME__}|${__EMAIL__}|${__NAME__}").split("\\|");
      String expectedLocal = parts[0].toLowerCase().replace(' ', '.');
      assertTrue(parts[1].startsWith(expectedLocal), parts[1]);
      assertEquals(parts[0], parts[2], "name should be stable within a document");
    }
  }

  @Test
  void rangesAreRespected() throws Exception {
    TextTemplateParser p = parser();
    DateTimeFormatter f = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    LocalDateTime lo = LocalDateTime.of(2020, 1, 1, 0, 0);
    LocalDateTime hi = LocalDateTime.of(2020, 1, 2, 0, 0);
    for (int i = 0; i < 200; i++) {
      LocalDateTime d = LocalDateTime.parse(p.parseString("${__DATE__}"), f);
      assertFalse(d.isBefore(lo) || d.isAfter(hi), d.toString());
      int qty = Integer.parseInt(p.parseString("${__QTY__}"));
      assertTrue(qty >= 1 && qty <= 3);
      assertTrue(p.parseString("${__TAGS__}").matches("[xy],[xy]"));
    }
  }

  @Test
  void xmlTemplateSubstitutesTextAndAttributes() throws Exception {
    XmlTemplateParser p = new XmlTemplateParser();
    String template = "<order id='NNNN'><!-- keep --><status>open</status><code>AA-NN</code></order>";
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    p.parseTemplate(new ByteArrayInputStream(template.getBytes(StandardCharsets.UTF_8)), out);
    String xml = out.toString(StandardCharsets.UTF_8.name());
    assertTrue(xml.matches("(?s).*<order id=\"[0-9]{4}\">.*"), xml);
    assertTrue(xml.contains("<status>open</status>"), xml);
    assertTrue(xml.matches("(?s).*<code>[A-Z]{2}-[0-9]{2}</code>.*"), xml);
    assertTrue(xml.contains("<!-- keep -->"), xml);
  }
}
