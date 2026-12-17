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

import java.util.Random;

/**
 * The shared schedule of a test with a {@link LoadProfile}: every user of
 * the test claims its next start time here, so the profile's rate is the
 * total for the test however many users run it. Users are workers: when
 * they are all busy the schedule keeps its times, and the wait is counted
 * in the response times (no coordinated omission).
 *
 * <p>The schedule starts with the first claim and ends after the last stage.
 */
public final class LoadSchedule {

  /** Report "falling behind" when the claimed start is this late. */
  static final double BEHIND_SECONDS = 1.0;
  /** ...at most this often. */
  static final long BEHIND_REPORT_NANOS = 10_000_000_000L;

  /** The result of a claim. */
  public static final class Claim {
    /** The scheduled start (System.nanoTime), unless {@link #end}. */
    public long startNanos;
    /** No more starts: the profile has ended. */
    public boolean end;
    /** Starts skipped because of max-backlog. */
    public long skipped;
    /** The stage that begins with this start, or -1. */
    public int newStage = -1;
    /** How late this start already is when it is over the behind limit, else 0. */
    public double behindSeconds;
  }

  private final LoadProfile profile;
  private final Random random;
  private long startNanos;
  private boolean started;
  private boolean finished;
  private double nextSec;
  private int lastStage = -1;
  private long lastBehindReport;
  private boolean behindReported;

  public LoadSchedule(LoadProfile profile) {
    this(profile, new Random());
  }

  LoadSchedule(LoadProfile profile, Random random) {
    this.profile = profile;
    this.random = random;
  }

  public LoadProfile getProfile() {
    return profile;
  }

  /** Operations until the next start: exactly 1 when even, random (exponential, mean 1) for poisson. */
  private double draw() {
    return profile.getArrivals() == LoadProfile.Arrivals.EVEN ? 1.0 : -Math.log(1.0 - random.nextDouble());
  }

  /** True once the last stage is over. */
  public synchronized boolean isFinished() {
    return finished;
  }

  /** When the schedule started (System.nanoTime), or 0 before the first claim. */
  public synchronized long getStartNanos() {
    return started ? startNanos : 0;
  }

  /**
   * Claims the next start.
   *
   * @param nowNanos   System.nanoTime()
   * @param maxBacklog with 0 or more: skip starts that are further behind than
   *                   that many operations at the current rate
   */
  public synchronized Claim claim(long nowNanos, long maxBacklog) {
    Claim c = new Claim();
    if (!started) {
      started = true;
      startNanos = nowNanos;
      nextSec = profile.rateAt(0) > 0 ? 0 : profile.advance(0, draw());
    }
    double now = (nowNanos - startNanos) / 1e9;
    while (true) {
      double slot = nextSec;
      int stage = profile.stageAt(slot);
      if (stage < 0) {
        finished = true;
        c.end = true;
        return c;
      }
      nextSec = profile.advance(slot, draw());
      double rate = profile.rateAt(slot);
      double behind = now - slot;
      if (maxBacklog >= 0 && rate > 0 && behind > (maxBacklog + 1) / rate) {
        c.skipped++;
        continue;
      }
      if (stage != lastStage) {
        lastStage = stage;
        c.newStage = stage;
      }
      // nanoTime has no fixed origin: compare with the last report only once there is one
      if (behind > BEHIND_SECONDS && (!behindReported || nowNanos - lastBehindReport > BEHIND_REPORT_NANOS)) {
        behindReported = true;
        lastBehindReport = nowNanos;
        c.behindSeconds = behind;
      }
      c.startNanos = startNanos + Math.round(slot * 1e9);
      return c;
    }
  }
}
