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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.stressframework.TestFiles;
import org.stressframework.results.ResponseTimeStats;

class StallWatchdogTest {

  @TempDir
  Path dir;

  private StallWatchdog watchdog;
  private final Map<String, String> telemetry = new ConcurrentHashMap<>();

  /** Blocks on its first iteration, like a call to a server that stopped answering. */
  public static class StuckTester extends IterativeStressTester {
    static volatile boolean ignoreInterrupts;
    static volatile CountDownLatch release;
    static final AtomicInteger aborts = new AtomicInteger();
    static final AtomicInteger recoveries = new AtomicInteger();

    @Override
    public String getTestType() {
      return "StuckTester";
    }

    @Override
    protected boolean runIteration(long iteration) throws Exception {
      if (iteration == 0) {
        if (ignoreInterrupts) {
          // like a blocking socket read: interrupts do not end it
          while (true) {
            try {
              if (release.await(10, TimeUnit.MILLISECONDS)) {
                break;
              }
            } catch (InterruptedException ignored) {
              // keep blocking
            }
          }
        } else {
          Thread.sleep(10_000);
        }
      }
      return true;
    }

    @Override
    public void abortOperation() {
      aborts.incrementAndGet();
    }

    @Override
    protected void recoverAfterStall() {
      recoveries.incrementAndGet();
    }
  }

  /** Its first operation is slow; the rest are fast. */
  public static class SlowFirstTester extends IterativeStressTester {
    @Override
    public String getTestType() {
      return "SlowFirstTester";
    }

    @Override
    protected boolean runIteration(long iteration) throws Exception {
      if (iteration == 0) {
        Thread.sleep(300);
      }
      return true;
    }
  }

  @BeforeEach
  void setUp() {
    ResponseTimeStats.global().reset();
    watchdog = new StallWatchdog(20);
    watchdog.setAbandonAfterMillis(200);
    StressContext.setStallWatchdog(watchdog);
    StressContext.setTelemetry(telemetry::put);
    StuckTester.ignoreInterrupts = false;
    StuckTester.release = new CountDownLatch(1);
    StuckTester.aborts.set(0);
    StuckTester.recoveries.set(0);
  }

  @AfterEach
  void tearDown() {
    StuckTester.release.countDown();
    StressContext.reset();
  }

  private String testFile(String testerClass, String extra) throws Exception {
    return TestFiles.write(dir, "t.xml",
        "<stresstest>\n"
            + "  <testtype>org.stressframework.core.StallWatchdogTest$" + testerClass + "</testtype>\n"
            + "  <toscreen>false</toscreen>\n"
            + extra
            + "</stresstest>");
  }

  private static void waitFor(BooleanSupplier condition) throws InterruptedException {
    long deadline = System.currentTimeMillis() + 10_000;
    while (!condition.getAsBoolean()) {
      assertTrue(System.currentTimeMillis() < deadline, "timed out waiting");
      Thread.sleep(10);
    }
  }

  @Test
  void stalledOperationFailsAndTheThreadCarriesOn() throws Exception {
    TestRunner runner = new TestRunner(testFile("StuckTester",
        "<iterations>5</iterations><maxtime>0.2</maxtime>"), 0);
    runner.start();
    assertTrue(runner.awaitDone(10_000));
    runner.join(5_000);

    assertFalse(runner.isAbandoned());
    ResponseTimeStats.Summary s = ResponseTimeStats.global().summary("StuckTester");
    assertEquals(5, s.count, "the thread went on to finish every iteration");
    assertEquals(1, s.failures, "the stalled operation is a failure");
    assertEquals(1, watchdog.getStalledCount());
    assertEquals(0, watchdog.getAbandonedCount());
    assertEquals(1, StuckTester.aborts.get());
    assertEquals(1, StuckTester.recoveries.get());
  }

  @Test
  void threadStuckPastAbandonAfterIsAbandonedThenRecovers() throws Exception {
    StuckTester.ignoreInterrupts = true;
    TestRunner runner = new TestRunner(testFile("StuckTester",
        "<iterations>5</iterations><maxtime>0.1</maxtime>"), 0);
    runner.start();
    assertTrue(runner.awaitDone(10_000), "awaitDone returns once the runner is abandoned");

    assertTrue(runner.isAbandoned());
    assertTrue(runner.isAlive(), "still stuck");
    assertFalse(runner.isActive());
    assertEquals(1, watchdog.getAbandonedCount());
    assertEquals(1, watchdog.getAbandonedNowCount());
    assertEquals("still stuck", telemetry.get("abandoned.1.status"));
    assertEquals("0", telemetry.get("abandoned.1.thread"));
    assertEquals("StuckTester", telemetry.get("abandoned.1.operation"));
    assertTrue(telemetry.get("abandoned.1.testfile").endsWith("t.xml"));
    String first = telemetry.get("abandoned.1.running_for");
    waitFor(() -> !first.equals(telemetry.get("abandoned.1.running_for")));

    StuckTester.release.countDown();
    runner.join(5_000);
    assertFalse(runner.isAlive(), "the thread ends once the call returns");
    assertTrue(runner.isAbandoned(), "and stays marked abandoned");
    assertEquals(1, watchdog.getRecoveredCount());
    assertTrue(telemetry.get("abandoned.1.status").startsWith("recovered after"), telemetry.toString());
    assertNotNull(telemetry.get("abandoned.1.finished"), "the finish time is recorded");
    assertEquals(0, watchdog.getAbandonedNowCount());
    ResponseTimeStats.Summary s = ResponseTimeStats.global().summary("StuckTester");
    assertEquals(1, s.count, "no more iterations after being abandoned");
    assertEquals(1, s.failures);
    assertEquals(0, StuckTester.recoveries.get(), "an abandoned thread does not reconnect");
  }

  @Test
  void abandonedThreadFreesItsSlotForAReplacement() throws Exception {
    StuckTester.ignoreInterrupts = true;
    ThreadManager tm = new ThreadManager(1);
    tm.setStaggerMillis(0);
    assertTrue(tm.addUser(testFile("StuckTester", "<iterations>5</iterations><maxtime>0.1</maxtime>")));
    assertEquals(1, tm.getCurrRunning());

    waitFor(() -> watchdog.getAbandonedCount() == 1);
    assertEquals(0, tm.getCurrRunning());
    assertEquals(1, tm.reapFinished());
    assertEquals(0, tm.getOpenPosition());
  }

  @Test
  void maxAbandonedLeavesFurtherStuckThreadsInTheirSlots() throws Exception {
    StuckTester.ignoreInterrupts = true;
    watchdog.setMaxAbandoned(1);
    String file = testFile("StuckTester", "<iterations>5</iterations><maxtime>0.1</maxtime>");
    TestRunner a = new TestRunner(file, 0);
    TestRunner b = new TestRunner(file, 1);
    a.start();
    b.start();
    waitFor(() -> watchdog.getStalledCount() == 2 && watchdog.getAbandonedCount() == 1);
    Thread.sleep(500);
    assertEquals(1, watchdog.getAbandonedCount(), "the cap holds");
    assertTrue(a.isActive() ^ b.isActive(), "one runner keeps its slot");
  }

  @Test
  void onlyOperationsWithAMaxTimeAreWatched() {
    StuckTester t = new StuckTester();
    assertNull(watchdog.begin(t, "op", -1), "no default and no test value");
    watchdog.setDefaultMaxMillis(1_000);
    StallWatchdog.Watch w = watchdog.begin(t, "op", -1);
    assertNotNull(w, "the default applies");
    assertEquals(1_000, w.getMaxMillis());
    w.end();
    assertNull(watchdog.begin(t, "op", 0), "a test's maxtime of 0 turns it off");
    StallWatchdog.Watch longer = watchdog.begin(t, "op", 120_000);
    assertEquals(120_000, longer.getMaxMillis(), "a test's maxtime overrides the default");
    longer.end();
  }

  @Test
  void rateModeCountsTheWaitBehindAStallInResponseTimes() throws Exception {
    TestRunner runner = new TestRunner(testFile("SlowFirstTester",
        "<iterations>20</iterations><rate>50</rate>"), 0);
    runner.start();
    runner.join(10_000);

    ResponseTimeStats.Summary s = ResponseTimeStats.global().summary("SlowFirstTester");
    assertEquals(20, s.count);
    assertNotNull(s.response, "rate-paced operations get response times");
    assertTrue(s.p50 < 50, "service time of the fast operations is small: " + s);
    assertTrue(s.response.p50 >= 50, "but they waited behind the slow one: " + s);
    assertTrue(s.response.max >= 290, s.toString());
  }
}
