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
package org.stressframework.db.querygen;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * A fixed-size random sample (reservoir sample) of records, shared by every
 * thread that loads into the same place, so queries are generated from the
 * whole load and not just one thread's part. It also counts the threads
 * using it, so the last one to finish can generate the queries.
 */
public final class QuerySampler {

  private static final Map<String, QuerySampler> SHARED = new ConcurrentHashMap<>();

  private final int size;
  private final List<Map<String, Object>> sample = new ArrayList<>();
  private long seen;
  private int users;

  public QuerySampler(int size) {
    this.size = Math.max(1, size);
  }

  /** The sampler shared under this key (created with this size on first use). */
  public static QuerySampler shared(String key, int size) {
    return SHARED.computeIfAbsent(key, k -> new QuerySampler(size));
  }

  /** Forgets every shared sampler (for tests). */
  public static void resetAll() {
    SHARED.clear();
  }

  public synchronized void offer(Map<String, Object> record) {
    seen++;
    if (sample.size() < size) {
      sample.add(record);
    } else {
      long i = ThreadLocalRandom.current().nextLong(seen);
      if (i < size) {
        sample.set((int) i, record);
      }
    }
  }

  public synchronized List<Map<String, Object>> snapshot() {
    return new ArrayList<>(sample);
  }

  /** Records offered so far. */
  public synchronized long getSeen() {
    return seen;
  }

  public synchronized void join() {
    users++;
  }

  /** Called when a thread finishes; true if it was the last one still using the sampler. */
  public synchronized boolean leave() {
    return --users <= 0;
  }
}
