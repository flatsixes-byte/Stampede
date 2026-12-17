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
package org.stressframework.core;

import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;

import org.stressframework.util.PathExpander;
import org.stressframework.util.XmlUtils;

/**
 * A test configuration file - the "what" of a run. Every tester's config
 * shares these elements; testers read their own extra elements from
 * {@link #getRootElement()} or the generic {@code <parameters>} block.
 *
 * <pre>
 * &lt;stresstest&gt;
 *   &lt;testtype perf="true"&gt;HttpTester&lt;/testtype&gt;  &lt;!-- registry name or class name --&gt;
 *   &lt;numloops&gt;1&lt;/numloops&gt;           &lt;!-- times the whole test repeats --&gt;
 *   &lt;iterations&gt;1000&lt;/iterations&gt;     &lt;!-- operations per loop (IterativeStressTester) --&gt;
 *   &lt;duration&gt;300&lt;/duration&gt;          &lt;!-- optional: stop after N seconds --&gt;
 *   &lt;rate&gt;20&lt;/rate&gt;                   &lt;!-- optional: max operations/sec per thread --&gt;
 *   &lt;sleeptime&gt;100&lt;/sleeptime&gt;        &lt;!-- max random pause between operations, ms --&gt;
 *   &lt;max-backlog&gt;50&lt;/max-backlog&gt;     &lt;!-- optional, with rate: most late operations sent to catch up;
 *                                       the rest are skipped and counted (default: no limit) --&gt;
 *   &lt;maxtime&gt;300&lt;/maxtime&gt;            &lt;!-- optional: seconds before an operation counts as stalled
 *                                       (overrides the stress config's max-time; 0 = never) --&gt;
 *   &lt;toscreen&gt;true&lt;/toscreen&gt;
 *   &lt;logoption&gt;debug&lt;/logoption&gt;      &lt;!-- debug | failures | none --&gt;
 *   &lt;logfilename&gt;auto&lt;/logfilename&gt;
 *   &lt;operation-name&gt;get-home&lt;/operation-name&gt;  &lt;!-- name used for stats --&gt;
 *   &lt;request_time_limit&gt;&lt;min&gt;1000&lt;/min&gt;&lt;max&gt;5000&lt;/max&gt;&lt;/request_time_limit&gt;
 *   &lt;parameters&gt;
 *     &lt;param name="url"&gt;http://localhost:8080/&lt;/param&gt;
 *   &lt;/parameters&gt;
 * &lt;/stresstest&gt;
 * </pre>
 *
 * <p>Subclasses should call {@code super(fileName)} and then walk
 * {@link #getRootElement()} for their own elements.
 */
public class TestData {

  private String dataFileName = "";
  private Element root;
  private String testType;
  private final Map<String, String> testTypeAttributes = new LinkedHashMap<>();
  private final Map<String, String> parameters = new LinkedHashMap<>();
  private boolean perfTest = false;
  private int numLoops = 1;
  private int iterations = 1;
  private long durationSeconds = 0;
  private double rate = 0.0;
  private long maxTimeMillis = -1;
  private long maxBacklog = -1;
  private int maxSleepTime = 0;
  private String logOption = "";
  private boolean toScreen = true;
  private String logFileName = "";
  private String outputFileName = "";
  private String operationName;
  protected int batchSize = 1;
  protected int minRequestTimeLimit = 0;
  protected int maxRequestTimeLimit = 0;

  public TestData() {
  }

  private LoadProfile loadProfile;

  public TestData(String fileName) throws IOException {
    this.dataFileName = PathExpander.expand(fileName);
    Document doc = XmlUtils.parse(dataFileName);
    this.root = doc.getDocumentElement();

    for (Element e : XmlUtils.childElements(root)) {
      String text = XmlUtils.getText(e);
      switch (e.getTagName().toLowerCase()) {
        case "testtype":
          testType = text;
          NamedNodeMap attrs = e.getAttributes();
          for (int i = 0; i < attrs.getLength(); i++) {
            Attr a = (Attr) attrs.item(i);
            testTypeAttributes.put(a.getName().toLowerCase(), a.getValue());
          }
          perfTest = Boolean.parseBoolean(testTypeAttributes.get("perf"));
          break;
        case "numloops": numLoops = XmlUtils.parseInt(text, numLoops); break;
        case "iterations": iterations = XmlUtils.parseInt(text, iterations); break;
        case "duration": durationSeconds = XmlUtils.parseLong(text, 0); break;
        case "rate": rate = XmlUtils.isBlank(text) ? 0.0 : Double.parseDouble(text); break;
        case "toscreen": toScreen = XmlUtils.parseBoolean(text, true); break;
        case "sleeptime": maxSleepTime = XmlUtils.parseInt(text, 0); break;
        case "max-backlog": maxBacklog = XmlUtils.parseLong(text, -1); break;
        case "maxtime": maxTimeMillis = XmlUtils.isBlank(text) ? -1 : Math.round(Double.parseDouble(text) * 1000); break;
        case "logoption": logOption = text; break;
        case "logfilename": logFileName = PathExpander.expand(text); break;
        case "outputfilename":
        case "outputfile":
          outputFileName = PathExpander.expand(text);
          break;
        case "operation-name": operationName = text; break;
        case "batchsize": batchSize = XmlUtils.parseInt(text, 1); break;
        case "load": loadProfile = LoadProfile.fromElement(e); break;
        case "request_time_limit":
          minRequestTimeLimit = XmlUtils.parseInt(XmlUtils.childText(e, "min"), 0);
          maxRequestTimeLimit = XmlUtils.parseInt(XmlUtils.childText(e, "max"), 0);
          break;
        case "parameters":
          for (Element p : XmlUtils.childElements(e)) {
            String name = p.getTagName().equalsIgnoreCase("param") ? p.getAttribute("name") : p.getTagName();
            if (!XmlUtils.isBlank(name)) {
              parameters.put(name, PathExpander.expand(XmlUtils.getText(p)));
            }
          }
          break;
        default:
          // left for subclasses to interpret
          break;
      }
    }
  }

  /** Expands STRESS_HOME / QA_HOME / TMP_DIR / ${VAR} in a path. */
  public String expandPath(String path) {
    return PathExpander.expand(path);
  }

  /** The root element of the config file, for subclasses to read their own elements. */
  public Element getRootElement() {
    return root;
  }

  /** Direct child elements of the root with the given tag. */
  public List<Element> getElements(String tagName) {
    return root == null ? Collections.emptyList() : XmlUtils.childElements(root, tagName);
  }

  /** Text of a direct child of the root, or null. */
  public String getElementText(String tagName) {
    return root == null ? null : XmlUtils.childText(root, tagName);
  }

  /**
   * A named parameter: first from {@code <parameters>}, then a direct child
   * element of the root with that name. Variables are expanded.
   */
  public String getParameter(String name) {
    String v = parameters.get(name);
    if (v == null) {
      v = PathExpander.expand(getElementText(name));
    }
    return v;
  }

  public String getParameter(String name, String defaultValue) {
    String v = getParameter(name);
    return XmlUtils.isBlank(v) ? defaultValue : v;
  }

  public int getIntParameter(String name, int defaultValue) {
    return XmlUtils.parseInt(getParameter(name), defaultValue);
  }

  public long getLongParameter(String name, long defaultValue) {
    return XmlUtils.parseLong(getParameter(name), defaultValue);
  }

  public boolean getBooleanParameter(String name, boolean defaultValue) {
    return XmlUtils.parseBoolean(getParameter(name), defaultValue);
  }

  public Map<String, String> getParameters() {
    return Collections.unmodifiableMap(parameters);
  }

  public void setParameter(String name, String value) {
    parameters.put(name, value);
  }

  /** An attribute of the {@code <testtype>} element (lower-cased name), or null. */
  public String getTestTypeAttribute(String name) {
    return testTypeAttributes.get(name.toLowerCase());
  }

  /**
   * A request time limit chosen uniformly between the configured min and
   * max, for testers that want to vary client timeouts. 0 when unset.
   */
  public int getRandomRequestTimeLimit() {
    if (maxRequestTimeLimit <= 0) {
      return minRequestTimeLimit;
    }
    int lo = Math.min(minRequestTimeLimit, maxRequestTimeLimit);
    return lo + ThreadLocalRandom.current().nextInt(maxRequestTimeLimit - lo + 1);
  }

  public String getDataFileName() { return dataFileName; }
  public String getTestType() { return testType; }
  public void setTestType(String testType) { this.testType = testType; }
  public boolean getIsPerfTest() { return perfTest; }
  public int getNumOfLoops() { return numLoops; }
  public void setNumOfLoops(int n) { numLoops = n; }
  public int getIterations() { return iterations; }
  public void setIterations(int n) { iterations = n; }
  public long getDurationSeconds() { return durationSeconds; }
  public void setDurationSeconds(long s) { durationSeconds = s; }
  public double getRate() { return rate; }
  public void setRate(double r) { rate = r; }
  /** Stall limit from {@code <maxtime>}, in ms: -1 when unset (use the run's default), 0 for none. */
  public long getMaxTimeMillis() { return maxTimeMillis; }
  public void setMaxTimeMillis(long ms) { maxTimeMillis = ms; }
  /**
   * With a rate: the most operations a thread that fell behind sends late to
   * catch up; older ones are skipped and counted. -1 (default) means no limit.
   */
  public long getMaxBacklog() { return maxBacklog; }
  /**
   * The {@code <load>} profile: a total arrival rate, in stages, shared by
   * every user of this test file. Null without one.
   */
  public LoadProfile getLoadProfile() { return loadProfile; }
  public void setLoadProfile(LoadProfile p) { loadProfile = p; }
  public void setMaxBacklog(long n) { maxBacklog = n; }
  /** Maximum random sleep between operations, in milliseconds. */
  public int getMaxSleepTime() { return maxSleepTime; }
  public void setMaxSleepTime(int ms) { maxSleepTime = ms; }
  public String getLogOption() { return logOption; }
  public void setLogOption(String s) { logOption = s; }
  public boolean getToScreen() { return toScreen; }
  public void setToScreen(boolean b) { toScreen = b; }
  public String getLogFileName() { return logFileName; }
  public void setLogFileName(String s) { logFileName = s; }
  public String getOutputFileName() { return outputFileName; }
  public String getOperationName() { return operationName; }
  public void setOperationName(String s) { operationName = s; }
  public int getBatchSize() { return batchSize; }
  public void setBatchSize(int size) { batchSize = size; }
  public int getMinRequestTimeLimit() { return minRequestTimeLimit; }
  public int getMaxRequestTimeLimit() { return maxRequestTimeLimit; }

  @Override
  public String toString() {
    return "#\n"
        + "TestType = " + testType + "\n"
        + "DataFile = " + dataFileName + "\n"
        + "PerfTest = " + perfTest + "\n"
        + "NumberOfLoops = " + numLoops + "\n"
        + "Iterations = " + iterations + "\n"
        + "DurationSeconds = " + durationSeconds + "\n"
        + "Rate = " + rate + "\n"
        + "MaxTimeMillis = " + maxTimeMillis + "\n"
        + "MaxSleepTime = " + maxSleepTime + "\n"
        + "LogOption = " + logOption + "\n"
        + "WriteToScreen = " + toScreen + "\n"
        + "LogFilename = " + logFileName + "\n"
        + "OutputFileName = " + outputFileName + "\n"
        + "Parameters = " + parameters + "\n";
  }
}
