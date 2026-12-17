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
package org.stressframework.net;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A small multi-client, line oriented TCP server.
 *
 * <p>This is the socket plumbing that the command processor and the telemetry
 * server share. Subclasses implement {@link #serve(ClientConnection)} to
 * handle a connected client.
 *
 * <p>A port of 0 binds an ephemeral port; {@link #getPort()} returns the
 * actual port once started.
 */
public abstract class LineServer {

  public static final int DEFAULT_MAX_CONNECTIONS = 10;

  protected final String name;
  protected volatile int port;
  protected volatile int maxConnections = DEFAULT_MAX_CONNECTIONS;
  protected volatile InetAddress bindAddress = null;

  /** The address the server listens on; null for every interface. */
  public InetAddress getBindAddress() {
    return bindAddress;
  }
  protected final Set<ClientConnection> connections = ConcurrentHashMap.newKeySet();

  private ServerSocket serverSocket;
  private Thread listener;
  private volatile boolean running = false;

  protected LineServer(String name, int port) {
    this.name = name;
    this.port = port;
  }

  public String getName() {
    return name;
  }

  /** The configured port before start, the bound port after. */
  public int getPort() {
    return port;
  }

  /** Changes the port. Ignored once the server is running. */
  public synchronized void setPort(int port) {
    if (!running) {
      this.port = port;
    }
  }

  /** Restricts the listening interface (null = all interfaces). Set before start. */
  public synchronized void setBindAddress(InetAddress address) {
    if (!running) {
      this.bindAddress = address;
    }
  }

  public void setMaxConnections(int max) {
    this.maxConnections = max;
  }

  public boolean isRunning() {
    return running;
  }

  public synchronized void start() throws IOException {
    if (running) {
      return;
    }
    serverSocket = new ServerSocket(port, 50, bindAddress);
    port = serverSocket.getLocalPort();
    running = true;
    listener = new Thread(this::acceptLoop, name + "-listener:" + port);
    listener.setDaemon(true);
    listener.start();
    log(name + " listening on port " + port);
  }

  public synchronized void stop() {
    running = false;
    if (serverSocket != null) {
      try {
        serverSocket.close();
      } catch (IOException e) {
        // ignore
      }
    }
    for (ClientConnection c : connections) {
      c.close();
    }
    connections.clear();
  }

  private void acceptLoop() {
    while (running) {
      try {
        Socket client = serverSocket.accept();
        addConnection(client);
      } catch (SocketException e) {
        // socket closed by stop()
        if (running) {
          log(e.toString());
        }
      } catch (IOException e) {
        log(e.toString());
      }
    }
  }

  protected void addConnection(Socket socket) throws IOException {
    if (connections.size() >= maxConnections) {
      try (PrintWriter out = new PrintWriter(socket.getOutputStream())) {
        out.print("Connection refused; the server is busy; please try again later\r\n");
        out.flush();
      }
      socket.close();
      log("connection refused to " + describe(socket) + ": max connections reached");
      return;
    }
    ClientConnection c = new ClientConnection(socket);
    connections.add(c);
    log("connected to " + describe(socket) + " on port " + socket.getLocalPort() + " for " + name);
    c.start();
    onConnect(c);
  }

  /** Hook called after a client connection thread has started. */
  protected void onConnect(ClientConnection connection) {
  }

  /** Handles a connected client; return to close the connection. */
  protected abstract void serve(ClientConnection connection) throws IOException;

  protected void endConnection(ClientConnection c) {
    connections.remove(c);
    c.close();
    log("connection to " + describe(c.socket) + " closed");
  }

  /** Writes the server's status (port, limits, current connections). */
  public void displayStatus(PrintWriter out) {
    out.print("SERVICE " + name + " ON PORT " + port + "\r\n");
    out.print("MAX CONNECTIONS: " + maxConnections + "\r\n");
    for (ClientConnection c : connections) {
      out.print("CONNECTED TO " + describe(c.socket) + " ON PORT " + c.socket.getLocalPort() + "\r\n");
    }
  }

  public void log(String s) {
    System.out.println(s);
  }

  private static String describe(Socket s) {
    return s.getInetAddress().getHostAddress() + ":" + s.getPort();
  }

  /** One connected client, served on its own thread. */
  public class ClientConnection extends Thread {
    protected final Socket socket;
    protected final BufferedReader in;
    protected final PrintWriter out;

    ClientConnection(Socket socket) throws IOException {
      super(name + "-connection:" + describe(socket));
      setDaemon(true);
      this.socket = socket;
      this.in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
      this.out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
    }

    /** The client's address, e.g. 127.0.0.1. */
    public String remoteAddress() {
      java.net.InetAddress a = socket.getInetAddress();
      return a == null ? "unknown" : a.getHostAddress();
    }

    public BufferedReader reader() {
      return in;
    }

    public PrintWriter writer() {
      return out;
    }

    /** Thread-safe write of one CRLF terminated line. */
    public void send(String line) {
      synchronized (out) {
        out.print(line);
        out.print("\r\n");
        out.flush();
      }
    }

    @Override
    public void run() {
      try {
        serve(this);
      } catch (IOException e) {
        if (running) {
          log(e.toString());
        }
      } finally {
        endConnection(this);
      }
    }

    void close() {
      try {
        socket.close();
      } catch (IOException e) {
        // ignore
      }
    }
  }
}
