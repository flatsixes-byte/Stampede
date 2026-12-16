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
package org.stressframework.command;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Client for the {@link CommandProcessor} port. Runs either interactively
 * or from a script of commands (one per line), which makes it easy to drive
 * a long running stress test from cron or another test harness - for
 * example raising {@code maxusers} at a set time.
 *
 * <pre>
 * java org.stressframework.command.CommandClient [-host h] [-port p] [-in script] [-delay millis]
 * </pre>
 */
public class CommandClient implements AutoCloseable {

  private final String host;
  private final int port;
  private Socket socket;
  private BufferedReader fromServer;
  private PrintWriter toServer;
  private long scriptDelayMillis = 1000L;

  public CommandClient(String host, int port) {
    this.host = host;
    this.port = port;
  }

  public void connect() throws IOException {
    socket = new Socket(host, port);
    fromServer = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
    toServer = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);
  }

  /** Delay between script commands, giving the server time to respond. */
  public void setScriptDelayMillis(long millis) {
    this.scriptDelayMillis = millis;
  }

  /** Copies server output to {@code out} until the connection closes. */
  private Thread startEcho(PrintStream out) {
    Thread echo = new Thread(() -> {
      try {
        String line;
        while ((line = fromServer.readLine()) != null) {
          if (!line.isEmpty()) {
            out.println(line);
            out.flush();
          }
        }
      } catch (IOException e) {
        // connection closed
      }
    }, "CommandClient-echo");
    echo.setDaemon(true);
    echo.start();
    return echo;
  }

  public void doScript(String scriptFile, PrintStream out) throws IOException {
    try (InputStream in = new FileInputStream(scriptFile)) {
      doScript(in, out);
    }
  }

  /** Sends each line of {@code in} as a command, then quits. */
  public void doScript(InputStream in, PrintStream out) throws IOException {
    Thread echo = startEcho(out);
    BufferedReader script = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
    String cmd;
    while ((cmd = script.readLine()) != null && echo.isAlive()) {
      String trimmed = cmd.trim();
      if (trimmed.isEmpty() || trimmed.startsWith("#")) {
        continue;
      }
      toServer.println(trimmed);
      sleepQuietly(scriptDelayMillis);
    }
    toServer.println("quit");
    joinQuietly(echo, 2000L);
  }

  /** Forwards lines typed on {@code in} until EOF or the server closes. */
  public void doInteractive(InputStream in, PrintStream out) throws IOException {
    Thread echo = startEcho(out);
    BufferedReader console = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
    String cmd;
    while (echo.isAlive() && (cmd = console.readLine()) != null) {
      toServer.println(cmd);
    }
    joinQuietly(echo, 2000L);
  }

  /** Sends a single command and returns everything the server wrote back. */
  public String sendCommand(String command, long waitMillis) throws IOException {
    StringBuilder response = new StringBuilder();
    toServer.println(command);
    long deadline = System.currentTimeMillis() + waitMillis;
    socket.setSoTimeout(200);
    char[] buf = new char[4096];
    while (System.currentTimeMillis() < deadline) {
      try {
        int n = fromServer.read(buf);
        if (n < 0) {
          break;
        }
        response.append(buf, 0, n);
      } catch (java.net.SocketTimeoutException e) {
        // keep waiting until the deadline
      }
    }
    return response.toString();
  }

  @Override
  public void close() throws IOException {
    if (socket != null) {
      socket.close();
    }
  }

  private static void sleepQuietly(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static void joinQuietly(Thread t, long millis) {
    try {
      t.join(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  public static void main(String[] args) {
    String hostname = "localhost";
    int port = CommandProcessor.DEFAULT_PORT;
    String input = null;
    long delay = 1000L;

    for (int i = 0; i < args.length; i++) {
      switch (args[i]) {
        case "-host": hostname = args[++i]; break;
        case "-port": port = Integer.parseInt(args[++i]); break;
        case "-in": input = args[++i]; break;
        case "-delay": delay = Long.parseLong(args[++i]); break;
        default:
          System.err.println("usage: CommandClient [-host h] [-port p] [-in script] [-delay millis]");
          System.exit(1);
      }
    }

    try (CommandClient client = new CommandClient(hostname, port)) {
      client.setScriptDelayMillis(delay);
      client.connect();
      if (input != null) {
        System.out.println("running script:  " + input);
        client.doScript(input, System.out);
      } else {
        client.doInteractive(System.in, System.out);
      }
    } catch (IOException e) {
      System.err.println("unable to talk to " + hostname + ":" + port + " - " + e.getMessage());
      System.exit(1);
    }
    System.exit(0);
  }
}
