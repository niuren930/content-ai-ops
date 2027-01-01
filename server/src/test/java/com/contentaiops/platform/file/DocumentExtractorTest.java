package com.contentaiops.platform.file;

import static org.assertj.core.api.Assertions.*;

import com.contentaiops.platform.domain.file.DocumentText;
import com.contentaiops.platform.infrastructure.preview.LocalDocumentExtractor;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.*;
import org.junit.jupiter.api.Test;

/** 验证正文范围独立于预览，真实 PDF 在单独 JVM 中提取。 */
class DocumentExtractorTest {
    /** 真实本地提取器。 */
    private final LocalDocumentExtractor extractor = new LocalDocumentExtractor();
    /** 组装最小可读部件，附加的批注不得进入索引。 */
    private DocumentText office(String kind, Map<String, String> parts) throws IOException {
        var data = new ByteArrayOutputStream();
        try (var archive = new ZipOutputStream(data)) {
            for (var part : parts.entrySet()) {
                archive.putNextEntry(new ZipEntry(part.getKey()));
                archive.write(part.getValue().getBytes(StandardCharsets.UTF_8));
                archive.closeEntry();
            }
        }
        return extractor.extract(data.toByteArray(), "application/vnd.openxmlformats-officedocument." + kind);
    }
    /** 跨越预览页数上限，检查共享字符串和公式的处理。 */
    @Test
    void indexesLaterSheetsAndSlides() throws IOException {
        assertThat(office(
                                "presentationml.presentation",
                                Map.of(
                                        "ppt/slides/slide21.xml",
                                        "<p><t>末页</t></p>",
                                        "ppt/slides/slide1.xml",
                                        "<p><t>首页</t></p>"))
                        .body())
                .isEqualTo("首页 末页");
        assertThat(office(
                                "spreadsheetml.sheet",
                                Map.of(
                                        "xl/sharedStrings.xml",
                                        "<si><t>课程</t></si>",
                                        "xl/worksheets/sheet3.xml",
                                        "<row><c t='s'><v>0</v></c><c><f>1+1</f><v>2</v></c></row>"))
                        .body())
                .isEqualTo("课程 2");
        assertThat(office(
                                "wordprocessingml.document",
                                Map.of("word/document.xml", "<p><t>说明书</t></p>", "word/comments.xml", "<t>隐藏批注</t>"))
                        .body())
                .isEqualTo("说明书");
        assertThatThrownBy(() -> office(
                        "wordprocessingml.document",
                        Map.of("word/document.xml", "<!DOCTYPE t [<!ENTITY a 'hidden'>]><t>&a;</t>")))
                .isInstanceOf(IOException.class);
    }
    /** 正文按原始大小写保存，零字节与空白统一，损坏的字节不按乱码索引。 */
    @Test
    void boundsAndNormalizesText() throws IOException {
        for (String mime : java.util.List.of("text/plain", "text/csv", "text/markdown")) {
            assertThat(extractor
                            .extract("A_01\t\n  型号\0校验".getBytes(StandardCharsets.UTF_8), mime)
                            .body())
                    .isEqualTo("A_01 型号 校验");
        }
        assertThat(extractor.extract(new byte[0], "text/plain").status()).isEqualTo(DocumentText.Status.EMPTY);
        assertThatThrownBy(() -> extractor.extract(new byte[] {(byte) 0xff}, "text/plain"))
                .isInstanceOf(IOException.class);
        var longText = extractor.extract(
                ("甲".repeat(DocumentText.MAX_CHARACTERS) + "乙").getBytes(StandardCharsets.UTF_8), "text/plain");
        assertThat(longText.status()).isEqualTo(DocumentText.Status.PARTIAL);
        assertThat(longText.body()).hasSize(DocumentText.MAX_CHARACTERS);
    }
    /** 真实 PDFBox 文档测试文字层和空白页。 */
    @Test
    void extractsPdfInWorker() throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var pdf = new PDDocument()) {
            var page = new PDPage();
            pdf.addPage(page);
            try (var content = new PDPageContentStream(pdf, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                content.newLineAtOffset(72, 720);
                content.showText("Handbook ABC-001");
                content.endText();
            }
            pdf.save(bytes);
        }
        assertThat(extractor.extract(bytes.toByteArray(), "application/pdf").body())
                .isEqualTo("Handbook ABC-001");
        assertThatThrownBy(() -> extractor.extract("invalid".getBytes(StandardCharsets.UTF_8), "application/pdf"))
                .isInstanceOf(IOException.class);
    }
}
