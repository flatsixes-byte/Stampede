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
package org.stressframework.core;

import java.util.Map;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

import org.stressframework.config.StressTestProperties;

/**
 * Maps {@code <testtype>} names to tester classes.
 *
 * <p>Testers are found three ways:
 * <ol>
 *   <li>{@link ServiceLoader} - any jar on the classpath listing classes in
 *       {@code META-INF/services/org.stressframework.core.StressTester};</li>
 *   <li>properties {@code stress.extension.1}, {@code stress.extension.2}, ...
 *       naming tester classes;</li>
 *   <li>a {@code <testtype>} that is itself a fully qualified class name.</li>
 * </ol>
 * Type names are case-insensitive.
 */
public final class TesterRegistry {

  public static final String EXTENSION_PROPERTY_PREFIX = "stress.extension.";

  private static final Map<String, Class<? extends StressTester>> TYPES = new ConcurrentHashMap<>();
  private static volatile boolean initialized = false;

  private TesterRegistry() {
  }

  /** Loads service providers and property-configured extensions (once). */
  public static synchronized void initialize() {
    if (initialized) {
      return;
    }
    loadServiceProviders();
    loadExtensions(StressTestProperties.getStressTestProperties());
    initialized = true;
  }

  public static void loadServiceProviders() {
    ServiceLoader<StressTester> loader = ServiceLoader.load(StressTester.class);
    try {
      for (StressTester tester : loader) {
        register(tester.getTestType(), tester.getClass());
      }
    } catch (ServiceConfigurationError e) {
      System.out.println("TesterRegistry: error loading service providers - " + e.getMessage());
    }
  }

  public static void loadExtensions(StressTestProperties props) {
    for (int i = 1; ; i++) {
      String className = props.getProperty(EXTENSION_PROPERTY_PREFIX + i);
      if (className == null) {
        break;
      }
      try {
        registerClassName(className.trim());
      } catch (ReflectiveOperationException | ClassCastException e) {
        System.out.println("TesterRegistry: cannot load extension " + className + " - " + e);
      }
    }
  }

  /** Registers a tester class under the name returned by its getTestType(). */
  public static String register(Class<? extends StressTester> testerClass) throws ReflectiveOperationException {
    String type = testerClass.getDeclaredConstructor().newInstance().getTestType();
    register(type, testerClass);
    return type;
  }

  public static void register(String testType, Class<? extends StressTester> testerClass) {
    if (testType == null || testerClass == null) {
      return;
    }
    Class<? extends StressTester> previous = TYPES.putIfAbsent(testType.toLowerCase(), testerClass);
    if (previous != null && previous != testerClass) {
      System.out.println("TesterRegistry: duplicate test type " + testType + " ("
          + testerClass.getName() + " ignored, keeping " + previous.getName() + ")");
    }
  }

  public static String registerClassName(String className) throws ReflectiveOperationException {
    Class<?> c = Class.forName(className);
    if (!StressTester.class.isAssignableFrom(c)) {
      throw new ClassCastException(className + " does not extend " + StressTester.class.getName());
    }
    return register(c.asSubclass(StressTester.class));
  }

  public static boolean isRegistered(String testType) {
    return testType != null && TYPES.containsKey(testType.toLowerCase());
  }

  /** Registered type names, sorted. */
  public static Set<String> getTestTypes() {
    Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    for (Class<? extends StressTester> c : TYPES.values()) {
      try {
        names.add(c.getDeclaredConstructor().newInstance().getTestType());
      } catch (ReflectiveOperationException e) {
        names.add(c.getName());
      }
    }
    return names;
  }

  /**
   * Creates a new tester for a type name or fully qualified class name.
   *
   * @throws IllegalArgumentException if no tester is known for the type
   */
  public static StressTester newTester(String testType) throws ReflectiveOperationException {
    if (testType == null) {
      throw new IllegalArgumentException("no <testtype> given");
    }
    initialize();
    Class<? extends StressTester> c = TYPES.get(testType.toLowerCase());
    if (c == null && testType.contains(".")) {
      registerClassName(testType);
      c = TYPES.get(testType.toLowerCase());
      if (c == null) {
        // registered under its own getTestType(); load it directly
        c = Class.forName(testType).asSubclass(StressTester.class);
      }
    }
    if (c == null) {
      throw new IllegalArgumentException("No suitable tester found for testType " + testType
          + " (known types: " + getTestTypes() + ")");
    }
    return c.getDeclaredConstructor().newInstance();
  }

  /** Forgets everything (for tests). */
  static synchronized void clear() {
    TYPES.clear();
    initialized = false;
  }
}
