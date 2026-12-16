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

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Follows a file like {@code tail -f}, handing each new line to registered
 * {@link TailObserver}s. Useful for watching a server log during a stress run
 * (for example, to flag errors or restarts as they happen).
 *
 * <p>Run it in its own thread with {@link #start()}, or drive it from the
 * caller with {@link #initialize()} and {@link #tailFile()}.
 */
public class Tail extends Thread {

  public static final long DEFAULT_INTERVAL_MILLIS = 1000L;

  protected final String filename;
  protected final long interval;
  protected final List<TailObserver> observers = new CopyOnWriteArrayList<>();
  protected volatile boolean shutdownRequested = false;
  protected volatile boolean isInitialized = false;
  protected boolean skipToCurrent = true;
  protected BufferedReader reader;

  public Tail(String filename) {
    this(filename, DEFAULT_INTERVAL_MILLIS);
  }

  public Tail(String filename, long intervalMillis) {
    super("Tail:" + filename);
    setDaemon(true);
    this.filename = filename;
    this.interval = intervalMillis > 0 ? intervalMillis : DEFAULT_INTERVAL_MILLIS;
  }

  /** When true (the default), existing content is skipped and only new lines are reported. */
  public void setSkipToCurrent(boolean skip) {
    this.skipToCurrent = skip;
  }

  public synchronized void initialize() throws IOException {
    if (filename == null) {
      throw new IllegalArgumentException("filename cannot be null");
    }
    if (isInitialized) {
      return;
    }
    reader = new BufferedReader(new FileReader(filename));
    if (skipToCurrent) {
      while (readLine() != null) {
        // discard existing content
      }
    }
    isInitialized = true;
  }

  public void cleanup() {
    shutdownRequested = true;
    if (reader != null) {
      try {
        reader.close();
      } catch (IOException e) {
        // ignore
      }
      reader = null;
    }
  }

  public void shutdown() {
    shutdownRequested = true;
    interrupt();
  }

  public void addObserver(TailObserver o) {
    if (o != null) {
      observers.add(o);
    }
  }

  public void removeObserver(TailObserver o) {
    observers.remove(o);
  }

  protected void notifyObservers(String line) {
    for (TailObserver observer : observers) {
      observer.doALine(line);
    }
  }

  /** Reads one line, or returns null when no complete line is available. */
  public String readLine() {
    if (reader == null) {
      return null;
    }
    try {
      return reader.readLine();
    } catch (IOException e) {
      e.printStackTrace();
      return null;
    }
  }

  /** Loops until shutdown, notifying observers (or stdout when there are none). */
  public void tailFile() {
    while (!shutdownRequested) {
      String line = readLine();
      if (line != null) {
        if (observers.isEmpty()) {
          System.out.println(line);
        } else {
          notifyObservers(line);
        }
      } else {
        try {
          Thread.sleep(interval);
        } catch (InterruptedException e) {
          break;
        }
      }
    }
  }

  @Override
  public void run() {
    try {
      initialize();
      tailFile();
    } catch (IOException e) {
      e.printStackTrace();
    } finally {
      cleanup();
    }
  }

  /** usage: Tail [-i intervalMillis] filename */
  public static void main(String[] args) throws Exception {
    Tail t;
    if (args.length == 1) {
      t = new Tail(args[0]);
    } else if (args.length == 3 && args[0].equals("-i")) {
      t = new Tail(args[2], Long.parseLong(args[1]));
    } else {
      System.err.println("usage:  java " + Tail.class.getName() + " [-i intervalMillis] filename");
      System.exit(1);
      return;
    }
    t.initialize();
    t.tailFile();
  }
}
