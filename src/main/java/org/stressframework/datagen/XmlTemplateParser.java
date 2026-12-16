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

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import org.stressframework.util.XmlUtils;

/**
 * Generates XML documents from an XML template. Every attribute value and
 * every text node whose (trimmed) content is a field token or an A/a/N
 * pattern is replaced; everything else is copied as-is.
 *
 * <pre>
 * &lt;customer id="NNNNNN"&gt;
 *   &lt;name&gt;__NAME__&lt;/name&gt;
 *   &lt;email&gt;__EMAIL__&lt;/email&gt;
 *   &lt;joined&gt;__JOIN_DATE__&lt;/joined&gt;
 * &lt;/customer&gt;
 * </pre>
 */
public class XmlTemplateParser extends AbstractTemplateParser {

  private boolean indent = true;

  public XmlTemplateParser() {
    super();
  }

  public XmlTemplateParser(ParseFieldManager fieldManager) {
    super(fieldManager);
  }

  public void setIndent(boolean indent) {
    this.indent = indent;
  }

  @Override
  public void parseTemplate(InputStream template, OutputStream output) throws TemplateParserException {
    startDocument();
    try {
      Document source = XmlUtils.parse(template);
      Document target = generate(source);
      Transformer transformer = TransformerFactory.newInstance().newTransformer();
      transformer.setOutputProperty(OutputKeys.INDENT, indent ? "yes" : "no");
      if (indent) {
        transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
      }
      transformer.transform(new DOMSource(target), new StreamResult(output));
    } catch (IOException | TransformerException e) {
      throw new TemplateParserException("unable to generate document: " + e.getMessage(), e);
    }
  }

  /** Generates a new DOM from a template DOM. */
  public Document generate(Document template) {
    Document target = XmlUtils.newDocumentBuilder().newDocument();
    Element root = template.getDocumentElement();
    target.appendChild(copy(root, target));
    return target;
  }

  private Node copy(Node source, Document target) {
    switch (source.getNodeType()) {
      case Node.ELEMENT_NODE: {
        Element src = (Element) source;
        Element dest = target.createElement(src.getTagName());
        NamedNodeMap attrs = src.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
          Attr a = (Attr) attrs.item(i);
          dest.setAttribute(a.getName(), parseField(a.getValue()));
        }
        NodeList children = src.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
          Node copied = copy(children.item(i), target);
          if (copied != null) {
            dest.appendChild(copied);
          }
        }
        return dest;
      }
      case Node.TEXT_NODE:
        if (indent && source.getNodeValue().trim().isEmpty()) {
          return null; // the serializer re-indents
        }
        return target.createTextNode(substituteText(source.getNodeValue()));
      case Node.CDATA_SECTION_NODE:
        return target.createCDATASection(substituteText(source.getNodeValue()));
      case Node.COMMENT_NODE:
        return target.createComment(source.getNodeValue());
      default:
        return target.importNode(source, true);
    }
  }

  /** Substitutes the trimmed text, preserving surrounding whitespace. */
  private String substituteText(String text) {
    String trimmed = text.trim();
    if (trimmed.isEmpty()) {
      return text;
    }
    String replaced = parseField(trimmed);
    if (replaced.equals(trimmed)) {
      return text;
    }
    int start = text.indexOf(trimmed);
    return text.substring(0, start) + replaced + text.substring(start + trimmed.length());
  }

  /** usage: XmlTemplateParser fieldConfig.xml template.xml [output.xml] */
  public static void main(String[] args) throws Exception {
    if (args.length < 2) {
      System.err.println("usage: XmlTemplateParser fieldConfig.xml template.xml [output.xml]");
      System.exit(1);
    }
    XmlTemplateParser parser = new XmlTemplateParser();
    parser.loadFieldConfig(args[0]);
    if (args.length < 3) {
      parser.parseTemplateFile(args[1], System.out);
    } else {
      parser.parseTemplateFile(args[1], args[2]);
    }
  }
}
