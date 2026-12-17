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

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Named sequences shared by every thread in the JVM, so that keys generated
 * with {@code ${SEQ}} are unique across all simulated users.
 *
 * <p>Sequences start at 1 unless {@link #startAt} is called before first use
 * (the test parameter {@code sequence-start} does this). Against a
 * persistent database, start each run past the previous run's keys, or use
 * {@code ${UUID}} keys instead.
 */
public final class Sequences {

  public static final String DEFAULT = "default";

  private static final Map<String, AtomicLong> SEQUENCES = new ConcurrentHashMap<>();

  private Sequences() {
  }

  public static long next(String name) {
    return SEQUENCES.computeIfAbsent(name == null ? DEFAULT : name, n -> new AtomicLong(1)).getAndIncrement();
  }

  /** Sets the first value of a sequence that has not been used yet; ignored once it has. */
  public static void startAt(String name, long start) {
    SEQUENCES.putIfAbsent(name == null ? DEFAULT : name, new AtomicLong(start));
  }

  /** Forgets every sequence (for tests). */
  public static void reset() {
    SEQUENCES.clear();
  }
}
