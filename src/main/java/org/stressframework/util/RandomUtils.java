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
package org.stressframework.util;

import java.util.List;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/** Random helpers used by testers and data generators. */
public final class RandomUtils {

  private RandomUtils() {
  }

  /** A string of random upper-case ASCII letters. */
  public static String randomString(int length) {
    StringBuilder sb = new StringBuilder(length);
    ThreadLocalRandom r = ThreadLocalRandom.current();
    for (int i = 0; i < length; i++) {
      sb.append((char) ('A' + r.nextInt(26)));
    }
    return sb.toString();
  }

  /** Uniform random int in [min, max] (inclusive). Arguments may be in either order. */
  public static int between(Random r, int min, int max) {
    int lo = Math.min(min, max);
    int hi = Math.max(min, max);
    return lo + r.nextInt(hi - lo + 1);
  }

  /** Uniform random long in [min, max] (inclusive). Arguments may be in either order. */
  public static long between(Random r, long min, long max) {
    long lo = Math.min(min, max);
    long hi = Math.max(min, max);
    if (lo == hi) {
      return lo;
    }
    long bound = hi - lo + 1;
    if (bound <= 0) { // overflow: range larger than Long.MAX_VALUE
      long v;
      do {
        v = r.nextLong();
      } while (v < lo || v > hi);
      return v;
    }
    return lo + (long) (r.nextDouble() * bound);
  }

  public static <T> T pick(Random r, List<T> list) {
    if (list == null || list.isEmpty()) {
      return null;
    }
    return list.get(r.nextInt(list.size()));
  }

  /**
   * Sleeps for a random time in [1, maxMillis]. Used to stagger load between
   * iterations so that every thread does not hit the target in lock step.
   */
  public static void randomSleep(long maxMillis) throws InterruptedException {
    long max = Math.max(1L, maxMillis);
    Thread.sleep(1L + ThreadLocalRandom.current().nextLong(max));
  }
}
