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
package org.stressframework.datagen;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Random;

/**
 * Character-pattern substitution used by the template parsers when a value
 * is not a configured field token.
 *
 * <p>A pattern consists only of {@code A} (random upper-case letter),
 * {@code a} (lower-case letter), {@code N}/{@code n} (digit) and the
 * literal separators {@code . - _ / space}. For example {@code AAA-NNNN}
 * might yield {@code QXT-0417}. Any other character means the value is not
 * a pattern and is returned unchanged.
 *
 * <p>The special values {@code __DATETIME_PRECISE_TIMESTAMP__} and
 * {@code YYYY-MM-DDTHH:MM:SS.NNNNNNN+NN:NN} produce a timestamp within a day
 * of now with a random UTC offset.
 */
public final class PatternExpander {

  public static final String PRECISE_TIMESTAMP = "__DATETIME_PRECISE_TIMESTAMP__";
  public static final String PRECISE_TIMESTAMP_PATTERN = "YYYY-MM-DDTHH:MM:SS.NNNNNNN+NN:NN";

  private static final DateTimeFormatter PRECISE =
      DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSSS");

  private PatternExpander() {
  }

  public static boolean isPattern(String value) {
    if (value == null || value.isEmpty()) {
      return false;
    }
    boolean hasPlaceholder = false;
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      switch (c) {
        case 'A': case 'a': case 'N': case 'n':
          hasPlaceholder = true;
          break;
        case '.': case '-': case '_': case ' ': case '/':
          break;
        default:
          return false;
      }
    }
    return hasPlaceholder;
  }

  /** Expands the value if it is a pattern; otherwise returns it unchanged. */
  public static String expand(String value, Random r) {
    if (value == null || value.isEmpty()) {
      return value;
    }
    if (PRECISE_TIMESTAMP.equals(value) || PRECISE_TIMESTAMP_PATTERN.equals(value)) {
      return preciseTimestamp(r);
    }
    if (!isPattern(value)) {
      return value;
    }
    StringBuilder sb = new StringBuilder(value.length());
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      switch (c) {
        case 'A': sb.append((char) ('A' + r.nextInt(26))); break;
        case 'a': sb.append((char) ('a' + r.nextInt(26))); break;
        case 'N':
        case 'n': sb.append((char) ('0' + r.nextInt(10))); break;
        default: sb.append(c); break;
      }
    }
    return sb.toString();
  }

  /** A timestamp within +/- one day of now, with a random UTC offset. */
  public static String preciseTimestamp(Random r) {
    long variationMillis = (long) ((r.nextDouble() * 2 - 1) * 86_400_000L);
    String ts = ZonedDateTime.now().plusNanos(variationMillis * 1_000_000L).format(PRECISE);
    return ts + randomOffset(r);
  }

  /** A plausible random UTC offset such as {@code +05:30} or {@code -08:00}. */
  public static String randomOffset(Random r) {
    int[] minutes = {0, 0, 0, 30, 45};
    return String.format("%c%02d:%02d", r.nextBoolean() ? '+' : '-', r.nextInt(13), minutes[r.nextInt(minutes.length)]);
  }
}
