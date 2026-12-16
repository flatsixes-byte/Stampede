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

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Connects to a {@link TelemetryServer} and forwards each {@code key: value}
 * line to registered observers.
 *
 * <p>With a reconnect interval set, the reader keeps trying to reconnect
 * when the server goes away - useful when monitoring hosts that restart.
 */
public class TelemetryReader extends Thread {

  private final String host;
  private final int port;
  private final List<TelemetryObserver> observers = new CopyOnWriteArrayList<>();
  private volatile boolean shutdownRequested = false;
  private volatile long reconnectIntervalMillis = 0L;
  private Socket socket;
  private BufferedReader fromServer;

  public TelemetryReader(String host, int port) {
    super("TelemetryReader:" + host + ":" + port);
    setDaemon(true);
    this.host = host;
    this.port = port;
  }

  public String getHost() {
    return host;
  }

  public int getPort() {
    return port;
  }

  /** 0 (the default) means stop when the connection is lost. */
  public void setReconnectIntervalMillis(long millis) {
    this.reconnectIntervalMillis = millis;
  }

  public synchronized void initialize() throws IOException {
    socket = new Socket(host, port);
    fromServer = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
  }

  public void shutdown() {
    shutdownRequested = true;
    closeSocket();
    interrupt();
  }

  private synchronized void closeSocket() {
    if (socket != null) {
      try {
        socket.close();
      } catch (IOException e) {
        // ignore
      }
      socket = null;
    }
  }

  public void addTelemetryObserver(TelemetryObserver observer) {
    if (observer != null) {
      observers.add(observer);
    }
  }

  public void removeTelemetryObserver(TelemetryObserver observer) {
    observers.remove(observer);
  }

  /** Parses a {@code key: value} line and notifies observers. */
  protected void sendToObservers(String line) {
    if (line == null) {
      return;
    }
    int colon = line.indexOf(':');
    if (colon < 0) {
      return;
    }
    String key = line.substring(0, colon).trim();
    String value = line.substring(colon + 1).trim();
    for (TelemetryObserver observer : observers) {
      observer.telemetryEvent(key, value);
    }
  }

  @Override
  public void run() {
    while (!shutdownRequested) {
      try {
        if (fromServer == null) {
          initialize();
        }
        String line;
        while (!shutdownRequested && (line = fromServer.readLine()) != null) {
          sendToObservers(line);
        }
      } catch (IOException e) {
        if (!shutdownRequested) {
          System.out.println("TelemetryReader " + host + ":" + port + " - " + e.getMessage());
        }
      }
      closeSocket();
      fromServer = null;
      if (shutdownRequested || reconnectIntervalMillis <= 0) {
        break;
      }
      try {
        Thread.sleep(reconnectIntervalMillis);
      } catch (InterruptedException e) {
        break;
      }
    }
  }

  /** Prints every telemetry event from a server. usage: TelemetryReader [host] [port] */
  public static void main(String[] args) throws Exception {
    String host = args.length > 0 ? args[0] : "localhost";
    int port = args.length > 1 ? Integer.parseInt(args[1]) : TelemetryServer.DEFAULT_PORT;
    TelemetryReader reader = new TelemetryReader(host, port);
    reader.addTelemetryObserver((k, v) -> System.out.println(k + ": " + v));
    reader.initialize();
    reader.start();
    reader.join();
  }
}
