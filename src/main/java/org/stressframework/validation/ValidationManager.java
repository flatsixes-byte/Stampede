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
package org.stressframework.validation;

import java.io.PrintWriter;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.stressframework.command.CommandHandler;

/**
 * Runs {@link Validator}s asynchronously on a pool of worker threads so
 * that verification does not slow down load generation.
 */
public class ValidationManager implements CommandHandler {

  public static final int DEFAULT_CONCURRENCY = 1;

  private final ExecutorService executor;
  private final int concurrency;
  private final AtomicLong passed = new AtomicLong();
  private final AtomicLong failed = new AtomicLong();
  private final AtomicLong pending = new AtomicLong();

  public ValidationManager() {
    this(DEFAULT_CONCURRENCY);
  }

  public ValidationManager(int concurrency) {
    this.concurrency = Math.max(1, concurrency);
    AtomicInteger n = new AtomicInteger();
    ThreadFactory factory = r -> {
      Thread t = new Thread(r, "validation-" + n.incrementAndGet());
      t.setDaemon(true);
      return t;
    };
    this.executor = Executors.newFixedThreadPool(this.concurrency, factory);
  }

  /** Queues a validator. */
  public void validateThis(Validator validator) {
    if (validator == null) {
      return;
    }
    pending.incrementAndGet();
    executor.execute(() -> run(validator));
  }

  /** Queues a validator, with a notifier the caller can wait on. */
  public CompletionNotifier validateThis(Validator validator, CompletionNotifier notifier) {
    CompletionNotifier n = notifier != null ? notifier : new CompletionNotifier();
    validateThis(new Validator() {
      @Override
      public boolean doValidation() throws Exception {
        n.startProcessing();
        return validator.doValidation();
      }

      @Override
      public void logResult(boolean ok) {
        validator.logResult(ok);
        n.notifyComplete(ok);
      }
    });
    return n;
  }

  private void run(Validator v) {
    boolean ok;
    try {
      ok = v.doValidation();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      ok = false;
    } catch (Exception e) {
      e.printStackTrace();
      ok = false;
    }
    try {
      v.logResult(ok);
    } catch (RuntimeException e) {
      e.printStackTrace();
    }
    (ok ? passed : failed).incrementAndGet();
    pending.decrementAndGet();
  }

  public long getPassedCount() {
    return passed.get();
  }

  public long getFailedCount() {
    return failed.get();
  }

  public long getPendingCount() {
    return pending.get();
  }

  /**
   * Stops accepting work and waits for queued validations to finish.
   *
   * @return true if everything completed within the timeout
   */
  public boolean shutdown(long timeoutMillis) {
    executor.shutdown();
    try {
      return executor.awaitTermination(timeoutMillis, TimeUnit.MILLISECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  @Override
  public void handleCmd(String cmd, String line, PrintWriter out) {
    if (cmd.equals("status")) {
      out.print("ValidationManager: threads " + concurrency + " passed " + passed.get()
          + " failed " + failed.get() + " pending " + pending.get() + "\r\n");
    }
  }
}
