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
package org.stressframework.db;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.w3c.dom.Element;

import org.stressframework.core.TestData;
import org.stressframework.util.XmlUtils;

/**
 * The shape of the records a test writes, independent of any database:
 *
 * <pre>
 * &lt;record&gt;
 *   &lt;field name="_id"          type="long"      key="true"&gt;${SEQ}&lt;/field&gt;
 *   &lt;field name="customer"     type="string"&gt;${__NAME__}&lt;/field&gt;
 *   &lt;field name="email"        type="string"&gt;${__EMAIL__}&lt;/field&gt;
 *   &lt;field name="qty"          type="int"       update="true"&gt;${__QUANTITY__}&lt;/field&gt;
 *   &lt;field name="address.city" type="string"    update="true"&gt;${__CITY__}&lt;/field&gt;
 *   &lt;field name="created"      type="timestamp"&gt;${__ORDER_DATE__}&lt;/field&gt;
 * &lt;/record&gt;
 * </pre>
 *
 * At most one field is the key. Fields marked {@code update="true"} are
 * the ones changed by updates; if none are marked, every non-key field is.
 */
public final class RecordSpec {

  private final List<FieldSpec> fields;
  private final FieldSpec keyField;

  public RecordSpec(List<FieldSpec> fields) {
    this.fields = Collections.unmodifiableList(new ArrayList<>(fields));
    FieldSpec key = null;
    for (FieldSpec f : this.fields) {
      if (f.isKey()) {
        if (key != null) {
          throw new IllegalArgumentException("only one field may be the key: " + key.getName() + ", " + f.getName());
        }
        key = f;
      }
    }
    this.keyField = key;
  }

  public static RecordSpec empty() {
    return new RecordSpec(Collections.<FieldSpec>emptyList());
  }

  /** Parses {@code <record><field .../>...</record>}. */
  public static RecordSpec fromElement(Element record) {
    List<FieldSpec> list = new ArrayList<>();
    for (Element f : XmlUtils.childElements(record, "field")) {
      list.add(FieldSpec.fromElement(f));
    }
    return new RecordSpec(list);
  }

  /** The {@code <record>} of a test file, or an empty spec if there is none. */
  public static RecordSpec fromTestData(TestData data) {
    List<Element> records = data.getElements("record");
    return records.isEmpty() ? empty() : fromElement(records.get(0));
  }

  public List<FieldSpec> getFields() {
    return fields;
  }

  public boolean isEmpty() {
    return fields.isEmpty();
  }

  /** The key field, or null. */
  public FieldSpec getKeyField() {
    return keyField;
  }

  public String getKeyFieldName() {
    return keyField == null ? null : keyField.getName();
  }

  /** The fields that updates change. */
  public List<FieldSpec> getUpdatableFields() {
    List<FieldSpec> marked = new ArrayList<>();
    for (FieldSpec f : fields) {
      if (f.isUpdatable() && !f.isKey()) {
        marked.add(f);
      }
    }
    if (!marked.isEmpty()) {
      return marked;
    }
    List<FieldSpec> all = new ArrayList<>();
    for (FieldSpec f : fields) {
      if (!f.isKey()) {
        all.add(f);
      }
    }
    return all;
  }

  /**
   * Compares each field of the spec in {@code expected} and {@code actual}
   * (see {@link Records#valuesEqual}). Fields the database adds, such as
   * generated ids or version numbers, are ignored.
   *
   * @return descriptions of the differences; empty if the records match
   */
  public List<String> verify(Map<String, Object> expected, Map<String, Object> actual) {
    List<String> diffs = new ArrayList<>();
    if (actual == null) {
      diffs.add("record not found");
      return diffs;
    }
    for (FieldSpec f : fields) {
      Object e = Records.getPath(expected, f.getName());
      Object a = Records.getPath(actual, f.getName());
      if (!Records.valuesEqual(e, a)) {
        diffs.add(f.getName() + ": expected <" + e + "> but was <" + a + ">");
      }
    }
    return diffs;
  }
}
