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

import java.io.IOException;
import java.io.PrintWriter;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.stressframework.net.LineServer;

/**
 * Text command port for controlling a running stress test (telnet friendly).
 *
 * <p>Built-in commands: {@code time}, {@code help}, {@code status},
 * {@code ports}, {@code quit}. Every other command is passed to each
 * registered {@link CommandHandler}; for example the StressManager handles
 * {@code shutdown}, {@code minusers}, {@code maxusers}, {@code test start}.
 *
 * <p>Connect with {@code telnet localhost 26666} or {@link CommandClient}.
 */
public class CommandProcessor extends LineServer implements CommandHandler {

  public static final int DEFAULT_PORT = 26666;
  public static final String PROMPT = "> ";

  private final List<CommandHandler> handlers = new CopyOnWriteArrayList<>();

  public CommandProcessor() {
    this(DEFAULT_PORT);
  }

  public CommandProcessor(int port) {
    super("CommandProcessor", port);
    addHandler(this);
  }

  public void addHandler(CommandHandler handler) {
    if (handler != null && !handlers.contains(handler)) {
      handlers.add(handler);
    }
  }

  public void removeHandler(CommandHandler handler) {
    handlers.remove(handler);
  }

  @Override
  public void handleCmd(String cmd, String line, PrintWriter out) {
    if (cmd.equals("ports")) {
      out.print("CommandProcessor " + port + "\r\n");
    }
  }

  /**
   * Executes one command line and writes the response to {@code out}.
   *
   * @return false when the client asked to quit
   */
  public boolean execute(String line, PrintWriter out) {
    return execute(line, out, "control port");
  }

  /** Commands that only report: everything else changes the run and is logged as a CONTROL event. */
  private static final java.util.Set<String> READ_ONLY = new java.util.HashSet<>(java.util.Arrays.asList(
      "quit", "exit", "time", "help", "status", "uptime", "stats", "ports", "testtypes", "telemetry",
      "get_property", "get_properties"));

  /**
   * Executes one command line from {@code source} (e.g. "control port
   * 127.0.0.1" or "control page 127.0.0.1") and writes the response to
   * {@code out}. A command that changes the run is logged as a CONTROL
   * event in the run's events.csv, so its effect can be found on the charts.
   *
   * @return false when the client asked to quit
   */
  public boolean execute(String line, PrintWriter out, String source) {
    String[] words = splitArgs(line);
    if (words.length == 0) {
      return true;
    }
    String command = words[0].toLowerCase();
    if (!READ_ONLY.contains(command)) {
      org.stressframework.results.RunResults.logEvent("CONTROL", "", "", "", -1,
          line.trim() + " | from " + source);
    }
    try {
      switch (command) {
        case "quit":
        case "exit":
          return false;
        case "time":
          out.print(new Date() + "\r\n");
          break;
        case "help":
          out.print("time\r\nhelp\r\nstatus\r\nports\r\nquit\r\n");
          dispatch(command, line, out);
          break;
        case "status":
          out.print("control is running\r\n");
          displayStatus(out);
          dispatch(command, line, out);
          break;
        default:
          dispatch(command, line, out);
          break;
      }
    } catch (RuntimeException e) {
      out.print("ERROR WHILE PARSING OR EXECUTING COMMAND:\r\n" + e + "\r\n");
      e.printStackTrace();
    }
    return true;
  }

  private void dispatch(String command, String line, PrintWriter out) {
    for (CommandHandler handler : handlers) {
      handler.handleCmd(command, line, out);
    }
  }

  @Override
  protected void serve(ClientConnection connection) throws IOException {
    PrintWriter out = connection.writer();
    while (true) {
      out.print(PROMPT);
      out.flush();
      String line = connection.reader().readLine();
      if (line == null) {
        break;
      }
      boolean keepGoing;
      synchronized (out) {
        keepGoing = execute(line, out, "control port " + connection.remoteAddress());
        out.flush();
      }
      if (!keepGoing) {
        break;
      }
    }
  }

  /** Splits a command line on whitespace. */
  public static String[] splitArgs(String line) {
    if (line == null || line.trim().isEmpty()) {
      return new String[0];
    }
    return line.trim().split("\\s+");
  }

  /** Returns the argument at index (0 = the command itself), or null. */
  public static String arg(String line, int index) {
    String[] args = splitArgs(line);
    return index < args.length ? args[index] : null;
  }
}
