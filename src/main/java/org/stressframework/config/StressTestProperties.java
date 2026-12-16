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
package org.stressframework.config;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.List;
import java.util.Properties;

import org.stressframework.util.PathExpander;

/**
 * Process-wide properties, loaded from an XML properties file
 * ({@link Properties#loadFromXML}) layered over defaults bundled in the jar.
 *
 * <p>Notable properties:
 * <ul>
 *   <li>{@code stress.extension.N} (N = 1, 2, ...) - class names of
 *       {@code StressTester} implementations to register</li>
 * </ul>
 * Properties can be read and changed at runtime through the command port
 * ({@code get_property}, {@code set_property}, {@code get_properties}).
 */
public final class StressTestProperties {

  /** Defaults bundled on the classpath. */
  public static final String DEFAULTS_RESOURCE = "/StressTestDefaults.xml";

  private static final StressTestProperties INSTANCE = new StressTestProperties();

  private volatile Properties properties = new Properties();

  private StressTestProperties() {
  }

  public static StressTestProperties getStressTestProperties() {
    return INSTANCE;
  }

  /** Loads only the bundled defaults. */
  public synchronized void initialize() throws IOException {
    properties = new Properties(loadDefaults());
  }

  /**
   * Loads a properties file over the bundled defaults. The name may be a
   * file path or a classpath resource.
   */
  public synchronized void initialize(String fileName) throws IOException {
    Properties p = new Properties(loadDefaults());
    if (fileName != null) {
      System.out.println("StressTestProperties:  loading from " + fileName);
      try (InputStream in = open(PathExpander.expand(fileName))) {
        p.loadFromXML(in);
      }
    }
    properties = p;
  }

  private static Properties loadDefaults() throws IOException {
    Properties defaults = new Properties();
    try (InputStream in = StressTestProperties.class.getResourceAsStream(DEFAULTS_RESOURCE)) {
      if (in != null) {
        defaults.loadFromXML(in);
      }
    }
    return defaults;
  }

  private static InputStream open(String fileName) throws IOException {
    File f = new File(fileName);
    if (f.exists()) {
      return new FileInputStream(f);
    }
    InputStream in = StressTestProperties.class.getResourceAsStream(
        fileName.startsWith("/") ? fileName : "/" + fileName);
    if (in == null) {
      throw new FileNotFoundException("cannot locate properties file:  " + fileName);
    }
    return in;
  }

  public String getProperty(String name) {
    return name == null ? null : properties.getProperty(name);
  }

  public String getProperty(String name, String defaultValue) {
    String v = getProperty(name);
    return v == null ? defaultValue : v;
  }

  /** A property with STRESS_HOME / ${VAR} style variables expanded. */
  public String getPropertyAsPath(String name) {
    return PathExpander.expand(getProperty(name));
  }

  public void setProperty(String name, String value) {
    if (name != null && value != null) {
      properties.setProperty(name, value);
    }
  }

  /** Every property name, including defaults, sorted. */
  public List<String> getPropertyNames() {
    List<String> names = new java.util.ArrayList<>(properties.stringPropertyNames());
    Collections.sort(names);
    return names;
  }
}
