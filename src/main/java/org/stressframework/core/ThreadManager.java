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

import java.io.PrintWriter;
import java.util.Arrays;

import org.stressframework.command.CommandHandler;
import org.stressframework.command.CommandProcessor;

/**
 * A fixed set of slots, each holding at most one running {@link TestRunner}.
 * The StressManager fills empty slots; finished runners are reaped so their
 * slots can be reused.
 *
 * <p>Commands: {@code thread stop <n>|all}, {@code output-interval <secs>},
 * {@code maxusers <n>} (grows the slot table), {@code status}.
 */
public class ThreadManager implements CommandHandler {

  public static final long DEFAULT_OUTPUT_INTERVAL_MILLIS = 240_000L;

  private TestRunner[] slots;
  private long lastOutputMillis = 0L;
  private volatile long outputIntervalMillis = DEFAULT_OUTPUT_INTERVAL_MILLIS;
  private volatile long staggerMillis = 100L;

  public ThreadManager(int maxThreads) {
    slots = new TestRunner[Math.max(1, maxThreads)];
  }

  /** Pause after starting each thread, so threads do not start in lock step. */
  public void setStaggerMillis(long millis) {
    staggerMillis = Math.max(0, millis);
  }

  public synchronized int getMaxThreads() {
    return slots.length;
  }

  /** Starts a test in a free slot. @return false if all slots are busy */
  public boolean addUser(String testFile) {
    TestRunner runner;
    synchronized (this) {
      int pos = getOpenPosition();
      if (pos < 0) {
        return false;
      }
      runner = new TestRunner(testFile, pos);
      slots[pos] = runner;
      System.out.println("adding user " + pos + ": " + testFile);
      runner.start();
    }
    stagger();
    return true;
  }

  /** Starts a test on request from the command port, growing the slot table if needed. */
  public boolean addCmdUser(String testFile) {
    synchronized (this) {
      if (getOpenPosition() < 0) {
        resizeThreads(slots.length + 1);
      }
    }
    return addUser(testFile);
  }

  private void stagger() {
    if (staggerMillis > 0) {
      try {
        Thread.sleep(staggerMillis);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
  }

  /** Number of slots with a live thread (abandoned threads do not count). */
  public synchronized int getCurrRunning() {
    int running = 0;
    for (TestRunner t : slots) {
      if (t != null && t.isActive()) {
        running++;
      }
    }
    return running;
  }

  public synchronized int getOpenPosition() {
    for (int i = 0; i < slots.length; i++) {
      if (slots[i] == null) {
        return i;
      }
    }
    return -1;
  }

  /** Clears slots whose thread has finished or been abandoned. @return the number cleared */
  public synchronized int reapFinished() {
    int reaped = 0;
    for (int i = 0; i < slots.length; i++) {
      if (slots[i] != null && !slots[i].isActive()) {
        System.out.println((slots[i].isAlive() ? "Abandoning user " : "Deleting user ") + i);
        slots[i] = null;
        reaped++;
      }
    }
    logThreadStates(reaped > 0);
    return reaped;
  }

  /** Prints each slot's state, at most once per output interval unless forced. */
  public synchronized void logThreadStates(boolean force) {
    long now = System.currentTimeMillis();
    if (!force && lastOutputMillis + outputIntervalMillis > now) {
      return;
    }
    for (int i = 0; i < slots.length; i++) {
      System.out.println(describeSlot(i));
    }
    lastOutputMillis = now;
  }

  private String describeSlot(int i) {
    TestRunner t = slots[i];
    if (t == null) {
      return "pos[" + i + "] is null";
    }
    return "pos[" + i + "] " + (t.isAlive() ? "alive" : "NOT alive") + ":  " + t;
  }

  public synchronized void stopAllTests() {
    for (TestRunner t : slots) {
      if (t != null) {
        t.setStop();
      }
    }
  }

  public synchronized boolean stopTest(int position) {
    if (position >= 0 && position < slots.length && slots[position] != null) {
      slots[position].setStop();
      return true;
    }
    return false;
  }

  /** Waits for all running threads to finish. @return true if all finished in time */
  public boolean joinAll(long timeoutMillis) throws InterruptedException {
    long deadline = System.currentTimeMillis() + timeoutMillis;
    TestRunner[] snapshot;
    synchronized (this) {
      snapshot = Arrays.copyOf(slots, slots.length);
    }
    for (TestRunner t : snapshot) {
      if (t != null) {
        long remaining = deadline - System.currentTimeMillis();
        if (remaining <= 0) {
          return false;
        }
        t.awaitDone(remaining);
      }
    }
    return getCurrRunning() == 0;
  }

  /** Grows the slot table; shrinking is not supported (running threads are kept). */
  public synchronized void resizeThreads(int newSize) {
    if (newSize > slots.length) {
      slots = Arrays.copyOf(slots, newSize);
    }
  }

  public void setOutputInterval(int secs) {
    if (secs > 0) {
      outputIntervalMillis = secs * 1000L;
    }
  }

  public int getOutputInterval() {
    return (int) (outputIntervalMillis / 1000L);
  }

  @Override
  public void handleCmd(String cmd, String line, PrintWriter out) {
    switch (cmd) {
      case "status":
        out.print("ThreadManager:\r\n");
        synchronized (this) {
          for (int i = 0; i < slots.length; i++) {
            out.print(describeSlot(i) + "\r\n");
          }
        }
        break;
      case "help":
        out.print("ThreadManager:\r\nthread stop <thread_num>\r\nthread stop all\r\noutput-interval <secs>\r\n");
        break;
      case "thread":
        if ("stop".equalsIgnoreCase(CommandProcessor.arg(line, 1))) {
          String which = CommandProcessor.arg(line, 2);
          out.print("stopping thread " + which + "\r\n");
          if ("all".equalsIgnoreCase(which)) {
            stopAllTests();
          } else if (which != null && !stopTest(Integer.parseInt(which))) {
            out.print("no thread at position " + which + "\r\n");
          }
        }
        break;
      case "maxusers": {
        String n = CommandProcessor.arg(line, 1);
        if (n != null) {
          resizeThreads(Integer.parseInt(n));
        }
        break;
      }
      case "output-interval": {
        String n = CommandProcessor.arg(line, 1);
        if (n != null) {
          setOutputInterval(Integer.parseInt(n));
        }
        break;
      }
      default:
        break;
    }
  }
}
