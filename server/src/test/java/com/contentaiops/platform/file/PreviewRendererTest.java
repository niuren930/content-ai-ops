package com.contentaiops.platform.file;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.contentaiops.platform.infrastructure.preview.LocalPreviewRenderer;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

/** 预览生成不依赖外部浏览器、文档转换服务或真实用户文件。 */
class PreviewRendererTest {
    /** 文档摘录统一入口。 */
    private final LocalPreviewRenderer renderer = new LocalPreviewRenderer();

    /** 生成最小文档部件，校验只提取允许路径。 */
    private String extract(String type, Map<String, String> entries) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (var entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return new String(
                renderer.excerpt(
                        new ByteArrayInputStream(bytes.toByteArray()),
                        "application/vnd.openxmlformats-officedocument." + type),
                StandardCharsets.UTF_8);
    }

    /** 纯文本、共享字符串和页序。 */
    @Test
    void readsSupportedOfficeText() throws IOException {
        assertThat(extract(
                        "wordprocessingml.document",
                        Map.of("word/document.xml", "<p><t>讲义</t></p>", "word/comments.xml", "<t>内部</t>")))
                .isEqualTo("讲义\n");
        assertThat(extract(
                        "spreadsheetml.sheet",
                        Map.of(
                                "xl/sharedStrings.xml",
                                "<si><t>姓名</t></si>",
                                "xl/worksheets/sheet1.xml",
                                "<row><c t='s'><v>0</v></c><c><f>1+1</f><v>2</v></c></row>")))
                .isEqualTo("姓名\t2\t\n");
        assertThat(extract(
                        "presentationml.presentation",
                        Map.of(
                                "ppt/slides/slide12.xml",
                                "<p><t>后</t></p>",
                                "ppt/slides/slide2.xml",
                                "<p><t>前</t></p>")))
                .containsSubsequence("第 2 页", "前", "第 12 页", "后");
    }

    /** 拒绝损坏图片、实体定义、超大部件及无法读取的内容。 */
    @Test
    void rejectsUnsafeOrOversizedInput() {
        assertThrows(IOException.class, () -> renderer.thumbnail(new ByteArrayInputStream(new byte[] {0, 1})));
        assertThrows(
                IOException.class,
                () -> extract(
                        "wordprocessingml.document",
                        Map.of("word/document.xml", "<!DOCTYPE t [<!ENTITY a 'hidden'>]><t>&a;</t>")));
        assertThrows(
                IOException.class,
                () -> extract(
                        "wordprocessingml.document", Map.of("word/document.xml", "x".repeat(3 * 1024 * 1024 + 1))));
        assertThrows(
                IOException.class,
                () -> extract("wordprocessingml.document", Map.of("word/comments.xml", "<t>备注</t>")));
    }
}
