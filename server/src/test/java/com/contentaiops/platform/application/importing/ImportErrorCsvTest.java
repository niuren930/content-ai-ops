package com.contentaiops.platform.application.importing;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 电子表格打开错误明细时不应执行公式。 */
class ImportErrorCsvTest {
    /** 前置空白、不可见字符和全角运算符也必须转为文本。 */
    @Test
    void protectsSpreadsheetPrefixes() {
        for (String input : List.of(
                "=1+1", "+1", "-1", "@SUM(A1)", " \t=2", "\rtext", "\ntext", "\uFEFF  ＝1", "\u200b＋1", "　－1", "＠1")) {
            assertThat(ImportErrorCsv.safe(input)).isEqualTo("'" + input);
        }
        assertThat(ImportErrorCsv.safe("正常-文本")).isEqualTo("正常-文本");
    }
    /** 没有问题行时只保留一个表头。 */
    @Test
    void emptyReportKeepsHeader() {
        String report = new String(ImportErrorCsv.encode(List.of()), StandardCharsets.UTF_8);
        assertThat(report).startsWith("\uFEFF原始行号").endsWith("\r\n");
        assertThat(report.lines().count()).isOne();
    }
}
