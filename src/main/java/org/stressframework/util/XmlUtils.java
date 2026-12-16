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
package org.stressframework.util;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

/**
 * XML helpers shared by every configuration reader in the framework.
 *
 * <p>The original code base carried a private copy of {@code getNodeText()} and
 * {@code isWhitespaceNode()} in nearly every class; they all live here now.
 */
public final class XmlUtils {

  private XmlUtils() {
  }

  /**
   * Creates a namespace-unaware document builder with external entity
   * resolution disabled (config files should never pull in remote content).
   */
  public static DocumentBuilder newDocumentBuilder() {
    try {
      DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
      factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
      factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
      factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
      factory.setExpandEntityReferences(false);
      return factory.newDocumentBuilder();
    } catch (ParserConfigurationException e) {
      throw new IllegalStateException("unable to create XML document builder", e);
    }
  }

  /** Parses a file, failing with a useful message when it is missing. */
  public static Document parse(File file) throws IOException {
    if (file == null || !file.canRead()) {
      throw new IOException("missing or unreadable file: "
          + (file == null ? "null" : file.getAbsolutePath()));
    }
    try {
      return newDocumentBuilder().parse(file);
    } catch (SAXException e) {
      throw new IOException("unable to parse " + file.getAbsolutePath() + ": " + e.getMessage(), e);
    }
  }

  public static Document parse(String fileName) throws IOException {
    return parse(fileName == null ? null : new File(fileName));
  }

  public static Document parse(InputStream in) throws IOException {
    try {
      return newDocumentBuilder().parse(in);
    } catch (SAXException e) {
      throw new IOException("unable to parse XML stream: " + e.getMessage(), e);
    }
  }

  /** True when the node is a text node holding nothing but whitespace. */
  public static boolean isWhitespaceNode(Node node) {
    return node != null
        && node.getNodeType() == Node.TEXT_NODE
        && node.getNodeValue().trim().isEmpty();
  }

  /**
   * Concatenates the direct text and CDATA children of an element, ignoring
   * whitespace-only text nodes, and trims the result. Returns {@code null}
   * when the node is not an element.
   */
  public static String getText(Node node) {
    if (node == null || node.getNodeType() != Node.ELEMENT_NODE) {
      return null;
    }
    StringBuilder text = new StringBuilder();
    NodeList children = node.getChildNodes();
    for (int i = 0; i < children.getLength(); i++) {
      Node child = children.item(i);
      short type = child.getNodeType();
      if ((type == Node.TEXT_NODE || type == Node.CDATA_SECTION_NODE) && !isWhitespaceNode(child)) {
        text.append(child.getNodeValue());
      }
    }
    return text.toString().trim();
  }

  /** The direct element children of a node, in document order. */
  public static List<Element> childElements(Node parent) {
    if (parent == null) {
      return Collections.emptyList();
    }
    List<Element> elements = new ArrayList<>();
    NodeList children = parent.getChildNodes();
    for (int i = 0; i < children.getLength(); i++) {
      if (children.item(i).getNodeType() == Node.ELEMENT_NODE) {
        elements.add((Element) children.item(i));
      }
    }
    return elements;
  }

  /** The direct element children with the given (case-insensitive) tag name. */
  public static List<Element> childElements(Node parent, String tagName) {
    List<Element> matches = new ArrayList<>();
    for (Element e : childElements(parent)) {
      if (e.getTagName().equalsIgnoreCase(tagName)) {
        matches.add(e);
      }
    }
    return matches;
  }

  /** First direct child element with the given tag name, or null. */
  public static Element firstChild(Node parent, String tagName) {
    for (Element e : childElements(parent)) {
      if (e.getTagName().equalsIgnoreCase(tagName)) {
        return e;
      }
    }
    return null;
  }

  /** Text of the first direct child element with the given tag, or null. */
  public static String childText(Node parent, String tagName) {
    return getText(firstChild(parent, tagName));
  }

  /** Text of the first descendant element with the given tag, or null. */
  public static String descendantText(Element parent, String tagName) {
    if (parent == null) {
      return null;
    }
    NodeList list = parent.getElementsByTagName(tagName);
    return list.getLength() == 0 ? null : getText(list.item(0));
  }

  public static boolean isBlank(String s) {
    return s == null || s.trim().isEmpty();
  }

  public static int parseInt(String s, int defaultValue) {
    return isBlank(s) ? defaultValue : Integer.parseInt(s.trim());
  }

  public static long parseLong(String s, long defaultValue) {
    return isBlank(s) ? defaultValue : Long.parseLong(s.trim());
  }

  public static boolean parseBoolean(String s, boolean defaultValue) {
    return isBlank(s) ? defaultValue : Boolean.parseBoolean(s.trim());
  }
}
