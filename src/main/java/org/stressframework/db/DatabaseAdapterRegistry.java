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
import java.util.Locale;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Finds {@link DatabaseAdapter}s by name. Adapters are discovered through
 * {@link ServiceLoader} ({@code META-INF/services/org.stressframework.db.DatabaseAdapter}),
 * registered in code, or named by fully qualified class name in the test
 * file's {@code <adapter>}. Names are case-insensitive.
 */
public final class DatabaseAdapterRegistry {

  private static final Map<String, Class<? extends DatabaseAdapter>> ADAPTERS = new ConcurrentHashMap<>();
  private static volatile boolean loaded = false;

  private DatabaseAdapterRegistry() {
  }

  private static void ensureLoaded() {
    if (loaded) {
      return;
    }
    synchronized (DatabaseAdapterRegistry.class) {
      if (loaded) {
        return;
      }
      ServiceLoader.load(DatabaseAdapter.class).stream()
          .forEach(p -> ADAPTERS.putIfAbsent(key(p.get().getName()), p.type()));
      loaded = true;
    }
  }

  private static String key(String name) {
    return name.trim().toLowerCase(Locale.ROOT);
  }

  public static void register(String name, Class<? extends DatabaseAdapter> type) {
    ensureLoaded();
    ADAPTERS.put(key(name), type);
  }

  public static boolean isRegistered(String name) {
    ensureLoaded();
    return ADAPTERS.containsKey(key(name));
  }

  public static List<String> getAdapterNames() {
    ensureLoaded();
    List<String> names = new ArrayList<>(ADAPTERS.keySet());
    Collections.sort(names);
    return names;
  }

  /** A new, unopened adapter for a registered name or a fully qualified class name. */
  public static DatabaseAdapter newAdapter(String nameOrClass) {
    if (nameOrClass == null || nameOrClass.trim().isEmpty()) {
      throw new IllegalArgumentException("no database adapter specified; known adapters: " + getAdapterNames());
    }
    ensureLoaded();
    Class<? extends DatabaseAdapter> type = ADAPTERS.get(key(nameOrClass));
    try {
      if (type == null) {
        Class<?> c;
        try {
          c = Class.forName(nameOrClass.trim());
        } catch (ClassNotFoundException e) {
          throw new IllegalArgumentException("unknown database adapter '" + nameOrClass
              + "'; known adapters: " + getAdapterNames());
        }
        if (!DatabaseAdapter.class.isAssignableFrom(c)) {
          throw new IllegalArgumentException(nameOrClass + " is not a DatabaseAdapter");
        }
        type = c.asSubclass(DatabaseAdapter.class);
      }
      return type.getDeclaredConstructor().newInstance();
    } catch (ReflectiveOperationException e) {
      throw new IllegalArgumentException("cannot create database adapter " + nameOrClass + ": " + e, e);
    }
  }
}
