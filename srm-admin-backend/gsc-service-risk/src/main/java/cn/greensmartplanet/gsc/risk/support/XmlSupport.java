package cn.greensmartplanet.gsc.risk.support;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * XML 解析工具（GDACS RSS / UN consolidated XML）
 * <p>
 * 安全：禁用 DTD 与外部实体（XXE），不加载外部 schema，不展开实体引用。
 * 这两个源都是固定结构的公开 XML，不需要 DTD；禁用后即使源被投毒也不会读本地文件。
 * <p>
 * 命名空间：关闭 namespaceAware，直接按带前缀的字面标签名取（如 {@code gdacs:alertlevel}），
 * 避免为两个源各写一套 NamespaceContext。
 *
 * @author gsc
 */
public final class XmlSupport {

    private XmlSupport() {
    }

    /**
     * 解析 XML 文本。
     *
     * @throws Exception 结构非法（由采集器包装成采集失败）
     */
    public static Document parse(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        // 1. XXE 防护：禁 DTD、禁外部实体、禁 XInclude
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        factory.setNamespaceAware(false);
        // 2. 忽略空白文本节点
        factory.setIgnoringElementContentWhitespace(false);
        return factory.newDocumentBuilder()
                .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
    }

    /** 直接子元素（按标签名，含前缀） */
    public static List<Element> childElements(Element parent, String tagName) {
        List<Element> result = new ArrayList<>();
        if (parent == null) {
            return result;
        }
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            if (node.getNodeType() == Node.ELEMENT_NODE && tagName.equals(node.getNodeName())) {
                result.add((Element) node);
            }
        }
        return result;
    }

    /** 第一个同名子元素的文本；不存在或空白返回 null */
    public static String childText(Element parent, String tagName) {
        List<Element> children = childElements(parent, tagName);
        if (children.isEmpty()) {
            return null;
        }
        return Texts.trimToNull(children.get(0).getTextContent());
    }

    /** 同名子元素的文本集合（如 UN 的多个 NATIONALITY/VALUE） */
    public static List<String> childTexts(Element parent, String tagName) {
        List<String> values = new ArrayList<>();
        for (Element child : childElements(parent, tagName)) {
            String text = Texts.trimToNull(child.getTextContent());
            if (text != null) {
                values.add(text);
            }
        }
        return values;
    }

    /** 后代元素（按标签名），元素较少时够用 */
    public static List<Element> descendants(Document document, String tagName) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = document.getElementsByTagName(tagName);
        for (int i = 0; i < nodes.getLength(); i++) {
            result.add((Element) nodes.item(i));
        }
        return result;
    }
}
