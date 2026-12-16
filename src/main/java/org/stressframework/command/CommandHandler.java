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

import java.io.PrintWriter;

/**
 * A component that responds to commands typed at the command port
 * (see {@link CommandProcessor}).
 *
 * <p>Every registered handler sees every command, so a handler should ignore
 * commands it does not recognise. On {@code help} a handler should print the
 * commands it supports; on {@code status} it should print its state.
 */
public interface CommandHandler {

  /**
   * @param cmd  the first word of the command line, lower-cased
   * @param line the full command line as typed
   * @param out  where to write the response; lines should end with CRLF
   */
  void handleCmd(String cmd, String line, PrintWriter out);
}
