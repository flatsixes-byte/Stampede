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
package org.stressframework.schedule;

import java.io.IOException;

import org.w3c.dom.Element;

import org.stressframework.core.TestData;
import org.stressframework.util.XmlUtils;

/**
 * Test data for scheduled testers.
 *
 * <pre>
 * &lt;trigger&gt;
 *   &lt;interval&gt;60&lt;/interval&gt;       &lt;!-- seconds; takes precedence over crontab --&gt;
 *   &lt;repeat&gt;10&lt;/repeat&gt;           &lt;!-- optional; default forever --&gt;
 *   &lt;start-delay&gt;5&lt;/start-delay&gt;  &lt;!-- optional seconds; default: next whole minute --&gt;
 *   &lt;crontab&gt;0 0/5 * * * ?&lt;/crontab&gt;  &lt;!-- Quartz cron syntax --&gt;
 * &lt;/trigger&gt;
 * </pre>
 * A top-level {@code <crontab>} is also accepted.
 */
public class ScheduleTestData extends TestData {

  protected String cronString;
  protected int interval = 0;
  protected int repeatCount = -1;
  protected int startDelaySeconds = -1;

  public ScheduleTestData() {
  }

  public ScheduleTestData(String configFile) throws IOException {
    super(configFile);
    String topLevelCron = getElementText("crontab");
    if (!XmlUtils.isBlank(topLevelCron)) {
      cronString = topLevelCron;
    }
    for (Element trigger : getElements("trigger")) {
      interval = XmlUtils.parseInt(XmlUtils.childText(trigger, "interval"), interval);
      repeatCount = XmlUtils.parseInt(XmlUtils.childText(trigger, "repeat"), repeatCount);
      startDelaySeconds = XmlUtils.parseInt(XmlUtils.childText(trigger, "start-delay"), startDelaySeconds);
      String cron = XmlUtils.childText(trigger, "crontab");
      if (!XmlUtils.isBlank(cron)) {
        cronString = cron;
      }
    }
  }

  public String getCronString() {
    return cronString;
  }

  public void setCronString(String cron) {
    this.cronString = cron;
  }

  /** Interval between firings in seconds (0 = use cron). */
  public int getInterval() {
    return interval;
  }

  public void setInterval(int seconds) {
    this.interval = seconds;
  }

  /** Extra firings after the first (-1 = forever). */
  public int getRepeatCount() {
    return repeatCount;
  }

  /** Seconds before the first firing (-1 = start at the next whole minute). */
  public int getStartDelaySeconds() {
    return startDelaySeconds;
  }

  public void setStartDelaySeconds(int seconds) {
    this.startDelaySeconds = seconds;
  }
}
