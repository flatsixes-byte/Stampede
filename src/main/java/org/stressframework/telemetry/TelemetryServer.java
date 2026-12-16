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
package org.stressframework.telemetry;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.stressframework.command.CommandHandler;
import org.stressframework.net.LineServer;

/**
 * Publishes telemetry as {@code key: value} lines to every connected client.
 *
 * <p>The last value seen for each key is retained, so a client that connects
 * late receives the current state immediately, and the whole state is
 * re-broadcast periodically. There is no history; this is a live view, not
 * a time series.
 *
 * <p>In-process consumers (such as the {@link TelemetryWatcher} running inside
 * the StressManager) can register with {@link #addLocalObserver} rather than
 * connecting through the socket.
 */
public class TelemetryServer extends LineServer implements TelemetryProvider, CommandHandler {

  public static final int DEFAULT_PORT = 26667;
  public static final long DEFAULT_REFRESH_INTERVAL_MILLIS = 180_000L;

  private final Map<String, String> telemetryData = new ConcurrentSkipListMap<>();
  private final List<TelemetryObserver> localObservers = new CopyOnWriteArrayList<>();
  private volatile long refreshInterval = DEFAULT_REFRESH_INTERVAL_MILLIS;
  private Thread refreshThread;

  public TelemetryServer() {
    this(DEFAULT_PORT);
  }

  public TelemetryServer(int port) {
    super("TelemetryServer", port);
  }

  public void setRefreshIntervalMillis(long millis) {
    this.refreshInterval = millis;
  }

  @Override
  public synchronized void start() throws IOException {
    if (isRunning()) {
      return;
    }
    super.start();
    refreshThread = new Thread(() -> {
      while (isRunning()) {
        try {
          Thread.sleep(refreshInterval);
          refreshTelemetry();
        } catch (InterruptedException e) {
          return;
        }
      }
    }, "TelemetryServer-refresh");
    refreshThread.setDaemon(true);
    refreshThread.start();
  }

  /** Tells clients we are going away, then closes everything. */
  public void shutdown() {
    for (ClientConnection c : connections) {
      c.send("STOP: shutting down");
    }
    if (refreshThread != null) {
      refreshThread.interrupt();
    }
    stop();
  }

  public void addLocalObserver(TelemetryObserver observer) {
    if (observer != null) {
      localObservers.add(observer);
    }
  }

  public void removeLocalObserver(TelemetryObserver observer) {
    localObservers.remove(observer);
  }

  @Override
  public void sendTelemetry(String key, String value) {
    if (key == null) {
      return;
    }
    String v = value == null ? "" : value.replace('\n', ' ').replace('\r', ' ');
    telemetryData.put(key, v);
    broadcast(key, v);
  }

  private void broadcast(String key, String value) {
    String line = key + ": " + value;
    for (ClientConnection c : connections) {
      c.send(line);
    }
    for (TelemetryObserver o : localObservers) {
      o.telemetryEvent(key, value);
    }
  }

  /** Re-sends the last known value of every key to every client. */
  public void refreshTelemetry() {
    broadcast("refreshThread.start", new Date().toString());
    for (Map.Entry<String, String> e : telemetryData.entrySet()) {
      broadcast(e.getKey(), e.getValue());
    }
    broadcast("refreshThread.stop", new Date().toString());
  }

  /** Last known value for a key, or null. */
  public String getValue(String key) {
    return telemetryData.get(key);
  }

  /** A sorted snapshot of every known key/value. */
  public Map<String, String> snapshot() {
    return Collections.unmodifiableMap(new TreeMap<>(telemetryData));
  }

  @Override
  protected void onConnect(ClientConnection c) {
    // bring the new client up to date straight away
    for (Map.Entry<String, String> e : telemetryData.entrySet()) {
      c.send(e.getKey() + ": " + e.getValue());
    }
  }

  @Override
  protected void serve(ClientConnection connection) throws IOException {
    String line;
    while ((line = connection.reader().readLine()) != null) {
      String cmd = line.trim().toLowerCase();
      if (cmd.equals("quit")) {
        break;
      } else if (cmd.equals("refresh")) {
        onConnect(connection);
      } else if (cmd.equals("time")) {
        connection.send("time: " + new Date());
      }
    }
  }

  @Override
  public void handleCmd(String cmd, String line, PrintWriter out) {
    if (cmd.equals("status")) {
      out.print("TelemetryServer\r\n");
      displayStatus(out);
    } else if (cmd.equals("ports")) {
      out.print("TelemetryServer " + port + "\r\n");
    } else if (cmd.equals("help")) {
      out.print("TelemetryServer:\r\ntelemetry dump\r\n");
    } else if (cmd.equals("telemetry")) {
      for (Map.Entry<String, String> e : telemetryData.entrySet()) {
        out.print(e.getKey() + ": " + e.getValue() + "\r\n");
      }
    }
  }
}
