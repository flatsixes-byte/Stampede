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
package org.stressframework.monitor;

import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A snapshot of host-wide CPU, memory and swap figures, read portably from
 * the JVM's operating system MXBean.
 */
public final class HostStats {

  public final int availableProcessors;
  public final double loadAverage;
  /** 0.0 - 1.0, or negative if unavailable. */
  public final double systemCpuLoad;
  public final long totalMemory;
  public final long freeMemory;
  public final long totalSwap;
  public final long freeSwap;

  private HostStats(int availableProcessors, double loadAverage, double systemCpuLoad,
                    long totalMemory, long freeMemory, long totalSwap, long freeSwap) {
    this.availableProcessors = availableProcessors;
    this.loadAverage = loadAverage;
    this.systemCpuLoad = systemCpuLoad;
    this.totalMemory = totalMemory;
    this.freeMemory = freeMemory;
    this.totalSwap = totalSwap;
    this.freeSwap = freeSwap;
  }

  @SuppressWarnings("deprecation") // the Java 11 names; still present in later JDKs
  public static HostStats sample() {
    OperatingSystemMXBean os = ManagementFactory.getOperatingSystemMXBean();
    long totalMem = -1;
    long freeMem = -1;
    long totalSwap = -1;
    long freeSwap = -1;
    double cpu = -1;
    if (os instanceof com.sun.management.OperatingSystemMXBean) {
      com.sun.management.OperatingSystemMXBean sun = (com.sun.management.OperatingSystemMXBean) os;
      totalMem = sun.getTotalPhysicalMemorySize();
      freeMem = sun.getFreePhysicalMemorySize();
      totalSwap = sun.getTotalSwapSpaceSize();
      freeSwap = sun.getFreeSwapSpaceSize();
      cpu = sun.getSystemCpuLoad();
    }
    return new HostStats(os.getAvailableProcessors(), os.getSystemLoadAverage(), cpu,
        totalMem, freeMem, totalSwap, freeSwap);
  }

  public long usedMemory() {
    return totalMemory < 0 ? -1 : totalMemory - freeMemory;
  }

  public long usedSwap() {
    return totalSwap < 0 ? -1 : totalSwap - freeSwap;
  }

  /** Values keyed by short name, ready to publish as telemetry. */
  public Map<String, String> toMap() {
    Map<String, String> m = new LinkedHashMap<>();
    m.put("processors", Integer.toString(availableProcessors));
    m.put("load_average", String.format("%.2f", loadAverage));
    m.put("cpu_percent", systemCpuLoad < 0 ? "n/a" : String.format("%.1f", systemCpuLoad * 100));
    m.put("total_memory", Long.toString(totalMemory));
    m.put("free_memory", Long.toString(freeMemory));
    m.put("used_memory", Long.toString(usedMemory()));
    m.put("total_swap", Long.toString(totalSwap));
    m.put("free_swap", Long.toString(freeSwap));
    m.put("used_swap", Long.toString(usedSwap()));
    return m;
  }

  @Override
  public String toString() {
    return "cpu " + toMap().get("cpu_percent") + "% load " + String.format("%.2f", loadAverage)
        + " mem total " + totalMemory + " free " + freeMemory
        + " swap total " + totalSwap + " free " + freeSwap;
  }
}
