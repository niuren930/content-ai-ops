package com.contentaiops.platform.infrastructure.preview;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.zip.ZipInputStream;
import javax.xml.stream.*;

/** 对办公文档只做有限的只读文本摘录，避免把标记、公式或关系作为可执行内容。 */
final class OfficeText {
    /** 整个包的累计解压字节限制，包括跳过的条目。 */
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    /** 每个目标部件最大字节数。 */
    private static final int MAX_PART = 3 * 1024 * 1024;
    /** 最多展示的字符数量。 */
    private static final int MAX_TEXT = 64000;

    /** 工具类不允许实例化。 */
    private OfficeText() {}

    /** 根据声明类型选择主文档、前二十张幻灯片或首个工作表。 */
    static byte[] read(InputStream input, String mime) throws IOException {
        boolean sheet = mime.endsWith("spreadsheetml.sheet");
        var parts = new TreeMap<Integer, byte[]>();
        byte[] buffer = new byte[8192];
        int total = 0, count = 0;
        try (var zip = new ZipInputStream(input)) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (++count > 1024) throw new IOException("文档部件过多");
                String name = entry.getName();
                int index = part(name, mime);
                var data = new ByteArrayOutputStream();
                for (int n = zip.read(buffer); n != -1; n = zip.read(buffer)) {
                    total += n;
                    if (total > MAX_BYTES) throw new IOException("文档解压超限");
                    if (index >= 0) {
                        if (data.size() + n > MAX_PART) throw new IOException("文档部件过大");
                        data.write(buffer, 0, n);
                    }
                }
                if (index >= 0) parts.put(index, data.toByteArray());
            }
        } catch (IllegalArgumentException e) {
            throw new IOException("文档容器无效", e);
        }
        var text = new StringBuilder();
        var strings = new ArrayList<String>();
        try {
            var factory = XMLInputFactory.newFactory();
            factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
            factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
            factory.setXMLResolver((publicId, systemId, baseUri, namespace) -> {
                throw new XMLStreamException("不允许外部引用");
            });
            for (var entry : parts.entrySet()) {
                if (text.length() >= MAX_TEXT) break;
                var xml = factory.createXMLStreamReader(new ByteArrayInputStream(entry.getValue()));
                try {
                    if (mime.endsWith("presentationml.presentation"))
                        text.append("第 ").append(entry.getKey()).append(" 页\n\n");
                    extract(xml, entry.getKey() == 0, sheet, strings, text);
                } finally {
                    xml.close();
                }
            }
        } catch (XMLStreamException | NumberFormatException e) {
            throw new IOException("文档结构无效", e);
        }
        if (text.toString().isBlank()) throw new IOException("没有可读取的正文");
        if (text.length() > MAX_TEXT) text.setLength(MAX_TEXT);
        return text.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** 只读固定内部路径，忽略批注、页眉、关系、脚本与嵌入对象。 */
    private static int part(String name, String mime) {
        if (mime.endsWith("wordprocessingml.document") && name.equals("word/document.xml")) return 1;
        if (mime.endsWith("spreadsheetml.sheet")) {
            if (name.equals("xl/sharedStrings.xml")) return 0;
            if (name.equals("xl/worksheets/sheet1.xml")) return 1;
        }
        if (mime.endsWith("presentationml.presentation") && name.matches("ppt/slides/slide([1-9]|1[0-9]|20)\\.xml"))
            return Integer.parseInt(name.substring(16, name.length() - 4));
        return -1;
    }

    /** 只处理文本节点；电子表格取缓存值，不计算公式。 */
    private static void extract(
            XMLStreamReader xml, boolean dictionary, boolean sheet, List<String> strings, StringBuilder text)
            throws XMLStreamException, IOException {
        boolean shared = false;
        var item = new StringBuilder();
        while (xml.hasNext() && text.length() < MAX_TEXT) {
            int event = xml.next();
            if (event == XMLStreamConstants.DTD || event == XMLStreamConstants.ENTITY_REFERENCE)
                throw new IOException("不支持实体定义");
            if (event == XMLStreamConstants.START_ELEMENT) {
                switch (xml.getLocalName()) {
                    case "c" -> shared = "s".equals(xml.getAttributeValue(null, "t"));
                    case "t" -> {
                        String value = xml.getElementText();
                        if (dictionary) item.append(value);
                        else text.append(value);
                    }
                    case "v" -> {
                        if (sheet && !dictionary) {
                            String value = xml.getElementText();
                            if (shared) {
                                int index = Integer.parseInt(value);
                                if (index < 0 || index >= strings.size()) throw new IOException("表格文本索引无效");
                                value = strings.get(index);
                            }
                            text.append(value);
                        }
                    }
                    case "br" -> text.append('\n');
                    default -> {}
                }
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                switch (xml.getLocalName()) {
                    case "si" -> {
                        if (strings.size() >= 50000) throw new IOException("表格字典过大");
                        strings.add(item.toString());
                        item.setLength(0);
                    }
                    case "c" -> text.append('\t');
                    case "p", "row" -> text.append('\n');
                    default -> {}
                }
            }
        }
    }
}
