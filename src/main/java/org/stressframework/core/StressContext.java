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

import org.stressframework.command.CommandProcessor;
import org.stressframework.connection.ConnectionData;
import org.stressframework.connection.ConnectionDataManager;
import org.stressframework.results.ResponseTimeStats;
import org.stressframework.telemetry.TelemetryProvider;
import org.stressframework.validation.ValidationManager;

/**
 * The shared services available to testers while a run is in progress.
 *
 * <p>The StressManager installs these when it starts. Testers run without a
 * manager (e.g. with {@code -t}) see nulls for the services that were not
 * started, and the {@link StressTester} helpers quietly do nothing.
 */
public final class StressContext {

  private static volatile TelemetryProvider telemetry;
  private static volatile ValidationManager validationManager;
  private static volatile CommandProcessor commandProcessor;
  private static StallWatchdog stallWatchdog;
  private static final java.util.Map<String, LoadSchedule> LOAD_SCHEDULES = new java.util.concurrent.ConcurrentHashMap<>();

  private StressContext() {
  }

  public static TelemetryProvider getTelemetry() {
    return telemetry;
  }

  public static void setTelemetry(TelemetryProvider provider) {
    telemetry = provider;
  }

  public static ValidationManager getValidationManager() {
    return validationManager;
  }

  public static void setValidationManager(ValidationManager manager) {
    validationManager = manager;
  }

  public static CommandProcessor getCommandProcessor() {
    return commandProcessor;
  }

  public static void setCommandProcessor(CommandProcessor processor) {
    commandProcessor = processor;
  }

  /** The run's stall watchdog, created on first use (off until a max time is set). */
  public static synchronized StallWatchdog getStallWatchdog() {
    if (stallWatchdog == null) {
      stallWatchdog = new StallWatchdog();
    }
    return stallWatchdog;
  }

  /** Replaces the stall watchdog (shutting down the old one). */
  public static synchronized void setStallWatchdog(StallWatchdog watchdog) {
    if (stallWatchdog != null && stallWatchdog != watchdog) {
      stallWatchdog.shutdown();
    }
    stallWatchdog = watchdog;
  }

  public static ConnectionData getConnectionData() {
    return ConnectionDataManager.getConnectionData();
  }

  public static ResponseTimeStats getStats() {
    return ResponseTimeStats.global();
  }

  /** Publishes telemetry if a telemetry server is running. */
  public static void sendTelemetry(String key, String value) {
    TelemetryProvider t = telemetry;
    if (t != null) {
      t.sendTelemetry(key, value);
    }
  }

  /**
   * The shared schedule of a test file with a load profile: every user of
   * {@code testFile} gets the same one, for the whole run.
   */
  public static LoadSchedule getLoadSchedule(String testFile, LoadProfile profile) {
    return LOAD_SCHEDULES.computeIfAbsent(testFile, k -> new LoadSchedule(profile));
  }

  /** The schedule of {@code testFile} if one of its users has started, else null. */
  public static LoadSchedule findLoadSchedule(String testFile) {
    return LOAD_SCHEDULES.get(testFile);
  }

  /** True when {@code testFile} has a load profile that has ended: no more users are needed for it. */
  public static boolean isLoadFinished(String testFile) {
    LoadSchedule s = LOAD_SCHEDULES.get(testFile);
    return s != null && s.isFinished();
  }

  private static volatile double serverMetricsSeconds;

  /** Seconds between samples of the database server's own statistics (from the stress config); 0 for none. */
  public static double getServerMetricsSeconds() {
    return serverMetricsSeconds;
  }

  public static void setServerMetricsSeconds(double seconds) {
    serverMetricsSeconds = seconds;
  }

  /** Clears every service (used on shutdown and between tests). */
  public static void reset() {
    LOAD_SCHEDULES.clear();
    serverMetricsSeconds = 0;
    telemetry = null;
    validationManager = null;
    commandProcessor = null;
    setStallWatchdog(null);
  }
}
