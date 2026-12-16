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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * A snapshot of one process of the system under test: PID, CPU time and
 * (on POSIX systems, via {@code ps}) virtual and resident memory.
 *
 * <p>The process is found by PID or by name - a substring of its command
 * path, preferring an exact executable-name match.
 */
public final class ProcessStats {

  public final long pid;
  public final String command;
  /** Kilobytes, or -1 if unavailable. */
  public final long virtualKb;
  /** Kilobytes, or -1 if unavailable. */
  public final long residentKb;
  public final Duration cpuTime;

  private ProcessStats(long pid, String command, long virtualKb, long residentKb, Duration cpuTime) {
    this.pid = pid;
    this.command = command;
    this.virtualKb = virtualKb;
    this.residentKb = residentKb;
    this.cpuTime = cpuTime;
  }

  /** Finds a live process whose command matches {@code name}. */
  public static Optional<ProcessHandle> findProcess(String name) {
    if (name == null || name.isEmpty()) {
      return Optional.empty();
    }
    long self = ProcessHandle.current().pid();
    return ProcessHandle.allProcesses()
        .filter(ProcessHandle::isAlive)
        .filter(ph -> ph.pid() != self)
        .filter(ph -> ph.info().command().map(c -> c.contains(name)).orElse(false))
        .min(Comparator.comparing((ProcessHandle ph) -> !isExactName(ph, name))
            .thenComparingLong(ProcessHandle::pid));
  }

  private static boolean isExactName(ProcessHandle ph, String name) {
    return ph.info().command()
        .map(c -> c.endsWith("/" + name) || c.endsWith("\\" + name) || c.equals(name))
        .orElse(false);
  }

  /** Samples a process by name; empty if no such process is running. */
  public static Optional<ProcessStats> sampleByName(String name) {
    return findProcess(name).map(ProcessStats::sample);
  }

  /** Samples a process by PID; empty if it is not running. */
  public static Optional<ProcessStats> sampleByPid(long pid) {
    return ProcessHandle.of(pid).filter(ProcessHandle::isAlive).map(ProcessStats::sample);
  }

  public static ProcessStats sample(ProcessHandle ph) {
    ProcessHandle.Info info = ph.info();
    long vsz = -1;
    long rss = -1;
    String[] ps = runPs(ph.pid());
    if (ps != null && ps.length >= 2) {
      vsz = parseLong(ps[0]);
      rss = parseLong(ps[1]);
    }
    return new ProcessStats(ph.pid(), info.command().orElse("?"), vsz, rss,
        info.totalCpuDuration().orElse(Duration.ZERO));
  }

  /** Runs {@code ps -o vsz=,rss= -p pid}; returns null where ps is unavailable. */
  private static String[] runPs(long pid) {
    try {
      Process p = new ProcessBuilder("ps", "-o", "vsz=,rss=", "-p", Long.toString(pid))
          .redirectErrorStream(true).start();
      String line;
      try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
        line = r.readLine();
      }
      if (!p.waitFor(5, TimeUnit.SECONDS)) {
        p.destroyForcibly();
        return null;
      }
      return line == null ? null : line.trim().split("\\s+");
    } catch (IOException e) {
      return null;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return null;
    }
  }

  private static long parseLong(String s) {
    try {
      return Long.parseLong(s.trim());
    } catch (NumberFormatException e) {
      return -1;
    }
  }

  public Map<String, String> toMap() {
    Map<String, String> m = new LinkedHashMap<>();
    m.put("pid", Long.toString(pid));
    m.put("virtual_kb", Long.toString(virtualKb));
    m.put("resident_kb", Long.toString(residentKb));
    m.put("cpu_time_secs", Long.toString(cpuTime.getSeconds()));
    return m;
  }

  @Override
  public String toString() {
    return "pid: " + pid + " virt: " + virtualKb + "k res: " + residentKb + "k cpu: " + cpuTime.getSeconds() + "s";
  }
}
