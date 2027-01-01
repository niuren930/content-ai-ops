package com.contentaiops.platform.infrastructure.preview;

import static org.assertj.core.api.Assertions.*;

import com.contentaiops.platform.application.file.TextIndexPolicy;
import com.contentaiops.platform.domain.file.DocumentText;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 不要求本机安装引擎，直接验证标准 TSV 的词边界、置信度和原页定位。 */
class LocalOcrTest {
    /** 引擎词级记录的原生列顺序。 */
    private static final String HEADER =
            "level\tpage_num\tblock_num\tpar_num\tline_num\tword_num\tleft\ttop\twidth\theight\tconf\ttext\n";
    /** 分页调用时引擎内部页码总是 1，外层必须按 PDF 页序定位。 */
    private String word(int line, String token, double score) {
        return "5\t1\t1\t1\t" + line + "\t1\t0\t0\t12\t10\t" + score + "\t" + token + "\n";
    }
    /** 中文按字分词时可以连续搜索，英文空格与 Unicode 偏移保持正确。 */
    @Test
    void keepsOriginalPageAndConfidence() throws Exception {
        var ocr = new LocalOcr("unused", "chi_sim+eng");
        ocr.append(1, HEADER + word(1, "设备", 93.3) + word(1, "保养", 84.1) + word(2, "𠀀", 92.5));
        ocr.append(2, HEADER);
        ocr.append(3, HEADER + word(1, "Model", 61) + word(1, "A01", 50));
        var text = ocr.result(true);
        assertThat(text.status()).isEqualTo(DocumentText.Status.PARTIAL);
        assertThat(text.body()).isEqualTo("设备保养 𠀀 Model A01");
        assertThat(text.pages()).containsExactly(new DocumentText.Page(1, 1, 90), new DocumentText.Page(3, 8, 56));
    }
    /** 空白识别结果和无效坐标要区分，禁止把故障伪装成空页。 */
    @Test
    void distinguishesBlankPagesFromCorruptOutput() throws Exception {
        var ocr = new LocalOcr("unused", "eng");
        ocr.append(1, HEADER);
        assertThat(ocr.result(false)).isEqualTo(new DocumentText(DocumentText.Status.EMPTY, "", true, List.of()));
        assertThatThrownBy(() -> ocr.append(1, "unexpected")).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> ocr.append(1, HEADER + word(1, "bad", Double.NaN)))
                .isInstanceOf(IOException.class);
        assertThatThrownBy(() -> new DocumentText(
                        DocumentText.Status.READY, "a", true, List.of(new DocumentText.Page(1, 2, 90))))
                .isInstanceOf(IllegalArgumentException.class);
    }
    /** 默认不处理图片，启用识别时路径和语言都必须由部署者明确提供且格式有效。 */
    @Test
    void optInDoesNotChangeDefaultFormats() {
        assertThat(new TextIndexPolicy(false).formats()).doesNotContain("image/jpeg", "image/png");
        assertThat(new TextIndexPolicy(true).formats()).contains("image/jpeg", "image/png", "application/pdf");
        assertThatThrownBy(() -> new LocalDocumentExtractor(new TextIndexPolicy(true), "relative", "eng"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LocalDocumentExtractor(
                        new TextIndexPolicy(true), System.getProperty("java.home") + "/bin/java", "--help"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LocalDocumentExtractor().extract(new byte[] {1}, "image/png"))
                .isInstanceOf(IOException.class);
    }
}
