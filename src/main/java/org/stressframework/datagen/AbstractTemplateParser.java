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
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import org.stressframework.util.PathExpander;

/**
 * Shared machinery for template parsers: field lookup, pattern fallback,
 * per-document context and file helpers.
 */
public abstract class AbstractTemplateParser implements TemplateParser {

  protected ParseFieldManager fieldManager;
  protected Map<String, Object> context = new HashMap<>();
  protected boolean patternSubstitution = true;
  protected boolean clearContextPerDocument = true;

  protected AbstractTemplateParser() {
    this(new BaseParseFieldManager());
  }

  protected AbstractTemplateParser(ParseFieldManager fieldManager) {
    this.fieldManager = fieldManager;
  }

  public ParseFieldManager getFieldManager() {
    return fieldManager;
  }

  public void setFieldManager(ParseFieldManager manager) {
    this.fieldManager = manager;
  }

  /** Convenience: loads {@code <custom-fields>} from a config file into the field manager. */
  public void loadFieldConfig(String fileName) throws IOException {
    if (!(fieldManager instanceof BaseParseFieldManager)) {
      throw new IllegalStateException("loadFieldConfig requires a BaseParseFieldManager");
    }
    ((BaseParseFieldManager) fieldManager).loadConfig(fileName);
  }

  /** When false, values that are not field tokens are never treated as A/a/N patterns. */
  public void setPatternSubstitution(boolean enabled) {
    this.patternSubstitution = enabled;
  }

  /** When true (default), the context is cleared at the start of each document. */
  public void setClearContextPerDocument(boolean clear) {
    this.clearContextPerDocument = clear;
  }

  public Map<String, Object> getContextData() {
    return context;
  }

  @Override
  public void setContextData(Map<String, Object> context) {
    this.context = context == null ? new HashMap<>() : context;
  }

  public void clearContext() {
    context.clear();
  }

  /** Field token, else pattern, else the value unchanged. */
  @Override
  public String parseField(String value) {
    if (value == null || value.isEmpty()) {
      return value;
    }
    ParseField field = fieldManager.getParseField(value);
    if (field != null) {
      return field.generateData(value, context);
    }
    return patternSubstitution ? PatternExpander.expand(value, fieldManager.getRandomNumberGenerator()) : value;
  }

  protected void startDocument() {
    if (clearContextPerDocument) {
      clearContext();
    }
  }

  /** Generates a document from a template file into an output stream. */
  public void parseTemplateFile(String templateFile, OutputStream out) throws TemplateParserException {
    try (InputStream in = new FileInputStream(PathExpander.expand(templateFile))) {
      parseTemplate(in, out);
    } catch (IOException e) {
      throw new TemplateParserException("cannot read template " + templateFile, e);
    }
  }

  /** Generates a document from a template file into an output file. */
  public void parseTemplateFile(String templateFile, String outputFile) throws TemplateParserException {
    try (OutputStream out = new FileOutputStream(PathExpander.expand(outputFile))) {
      parseTemplateFile(templateFile, out);
    } catch (IOException e) {
      throw new TemplateParserException("cannot write " + outputFile, e);
    }
  }

  /** Generates a document from a template file and returns it as a string. */
  public String generate(String templateFile) throws TemplateParserException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    parseTemplateFile(templateFile, out);
    return new String(out.toByteArray(), StandardCharsets.UTF_8);
  }
}
