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
package org.stressframework.datagen.fields;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import org.w3c.dom.Element;

import org.stressframework.datagen.BaseParseField;
import org.stressframework.datagen.PatternExpander;
import org.stressframework.util.RandomUtils;
import org.stressframework.util.XmlUtils;

/**
 * Dates and times: the current time, a range around now, or an explicit
 * range, in any format and time zone.
 *
 * <pre>
 * &lt;field_type&gt;range_variable&lt;/field_type&gt;   &lt;!-- use_current_time | range_variable | range_explicit --&gt;
 *
 * &lt;!-- range_variable: now minus/plus these many milliseconds --&gt;
 * &lt;range_before_current_time&gt;86400000&lt;/range_before_current_time&gt;
 * &lt;range_after_current_time&gt;0&lt;/range_after_current_time&gt;
 *
 * &lt;!-- range_explicit: yyyy-MM-dd'T'HH:mm:ss, or "now" --&gt;
 * &lt;range_start_time&gt;2020-01-01T00:00:00&lt;/range_start_time&gt;
 * &lt;range_end_time&gt;now&lt;/range_end_time&gt;
 *
 * &lt;format_string&gt;yyyy-MM-dd'T'HH:mm:ss.SSS&lt;/format_string&gt;  &lt;!-- java.time pattern --&gt;
 * &lt;timezone&gt;UTC&lt;/timezone&gt;                &lt;!-- default: system zone --&gt;
 * &lt;append_offset&gt;true&lt;/append_offset&gt;     &lt;!-- add a random +HH:MM offset --&gt;
 * </pre>
 */
public class DateTimeField extends BaseParseField {

  public static final String DEFAULT_FORMAT = "yyyy-MM-dd'T'HH:mm:ss.SSS";
  private static final DateTimeFormatter RANGE_INPUT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

  enum Mode { CURRENT, RANGE_VARIABLE, RANGE_EXPLICIT }

  private Mode mode = Mode.CURRENT;
  private long beforeMillis = 0L;
  private long afterMillis = 0L;
  private String rangeStart;
  private String rangeEnd;
  private String format = DEFAULT_FORMAT;
  private ZoneId zone = ZoneId.systemDefault();
  private boolean appendOffset = false;
  private DateTimeFormatter formatter;

  @Override
  protected void configure(String tag, Element element) {
    String text = text(element);
    switch (tag) {
      case "field_type":
        mode = parseMode(text);
        break;
      case "use_current_time":
        mode = Mode.CURRENT;
        break;
      case "range_variable":
        mode = Mode.RANGE_VARIABLE;
        break;
      case "range_explicit":
        mode = Mode.RANGE_EXPLICIT;
        break;
      case "range_before_current_time":
        beforeMillis = Math.abs(XmlUtils.parseLong(text, 0));
        break;
      case "range_after_current_time":
        afterMillis = Math.abs(XmlUtils.parseLong(text, 0));
        break;
      case "range_start_time":
        rangeStart = text;
        break;
      case "range_end_time":
        rangeEnd = text;
        break;
      case "format_string":
        if (!XmlUtils.isBlank(text)) {
          format = text;
        }
        break;
      case "timezone":
        if (!XmlUtils.isBlank(text)) {
          zone = ZoneId.of(text);
        }
        break;
      case "append_offset":
        appendOffset = XmlUtils.parseBoolean(text, false);
        break;
      default:
        break;
    }
  }

  private static Mode parseMode(String text) {
    if (text == null) {
      return Mode.CURRENT;
    }
    switch (text.trim().toLowerCase()) {
      case "range_variable": return Mode.RANGE_VARIABLE;
      case "range_explicit": return Mode.RANGE_EXPLICIT;
      default: return Mode.CURRENT;
    }
  }

  @Override
  protected void afterConfigure() {
    formatter = DateTimeFormatter.ofPattern(format);
  }

  /** Programmatic configuration. */
  public void setFormat(String pattern) {
    this.format = pattern;
    this.formatter = DateTimeFormatter.ofPattern(pattern);
  }

  public void setZone(ZoneId zone) {
    this.zone = zone;
  }

  public void setRangeVariable(long beforeMillis, long afterMillis) {
    this.mode = Mode.RANGE_VARIABLE;
    this.beforeMillis = Math.abs(beforeMillis);
    this.afterMillis = Math.abs(afterMillis);
  }

  public void setRangeExplicit(String start, String end) {
    this.mode = Mode.RANGE_EXPLICIT;
    this.rangeStart = start;
    this.rangeEnd = end;
  }

  private long toMillis(String value, long now) {
    if (value == null || value.equalsIgnoreCase("now")) {
      return now;
    }
    return LocalDateTime.parse(value.trim(), RANGE_INPUT).atZone(zone).toInstant().toEpochMilli();
  }

  /** The instant the next value will be drawn from. */
  long nextMillis() {
    long now = System.currentTimeMillis();
    switch (mode) {
      case RANGE_VARIABLE:
        return RandomUtils.between(random(), now - beforeMillis, now + afterMillis);
      case RANGE_EXPLICIT:
        return RandomUtils.between(random(), toMillis(rangeStart, now), toMillis(rangeEnd, now));
      default:
        return now;
    }
  }

  @Override
  public String generateData(String token) {
    if (formatter == null) {
      afterConfigure();
    }
    String s = formatter.format(Instant.ofEpochMilli(nextMillis()).atZone(zone));
    return appendOffset ? s + PatternExpander.randomOffset(random()) : s;
  }
}
