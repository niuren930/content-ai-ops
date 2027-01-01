package com.contentaiops.platform.application.report;

import static org.assertj.core.api.Assertions.*;

import com.contentaiops.platform.domain.insights.*;
import com.contentaiops.platform.domain.insights.ReportJob.*;
import com.contentaiops.platform.domain.insights.ReportSnapshot.*;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.*;
import org.junit.jupiter.api.Test;

/** 验证不可信标题、无值和冻结条件在三种格式中的边界。 */
class ReportFileTest {
    /** 仅使用合成输入测试危险前缀、换行、表格符和链接。 */
    @Test
    void safeAcrossFormats() {
        var t = OffsetDateTime.parse("2026-05-01T12:00:00Z");
        var id = UUID.randomUUID();
        var p = new Parameters("core.usage", id, null, null, null, true, false);
        var d = new Document(
                p,
                1,
                "<script>示例</script>",
                t,
                id,
                "清单 & 受众",
                List.of("已失效"),
                List.of(new Figure("使用率", "人", Metric.unavailable("core.use_rate", "PERCENT", "NO_SNAPSHOT"))),
                List.of(new Row(id, "  ＝1+1", "含逗号,和\"引号\""), new Row(id, "@函数", "`|\n[文字](javascript:示例)<img>")));
        var files = new EnumMap<Kind, String>(Kind.class);
        for (var format : List.of(Kind.HTML, Kind.CSV, Kind.MARKDOWN)) {
            var text =
                    new String(ReportFile.encode(format, id, 3, t.plusMinutes(1), d, "原版过时"), StandardCharsets.UTF_8);
            files.put(format, text);
            assertThat(text)
                    .contains(
                            id.toString(),
                            "core.use_rate v1",
                            "NO_SNAPSHOT",
                            "原版过时",
                            "第 3 版",
                            t.toString(),
                            t.plusMinutes(1).toString());
        }
        assertThat(files.get(Kind.HTML))
                .doesNotContain("<script>", "<img>")
                .contains("&lt;script&gt;", "&amp;", "default-src 'none'");
        assertThat(files.get(Kind.MARKDOWN))
                .doesNotContain("<script>", "<img>", "`|\n[")
                .contains("｀｜ [文字]");
        assertThat(files.get(Kind.CSV)).startsWith("\uFEFF").contains("\"'  ＝1+1\"", "\"'@函数\"", "含逗号,和\"\"引号\"\"");
    }
    /** 参数串用、证据截断和伪造处理人均需拒绝。 */
    @Test
    void rejectsUnsupportedScopesAndTruncation() {
        var id = UUID.randomUUID();
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new Parameters("core.readiness", id, MetricPeriod.ALL, null, null, true, false));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new Parameters("core.production", null, MetricPeriod.ALL, null, null, true, true));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new Parameters("external", id, null, null, null, true, false));
        var p = new Parameters("core.production", null, MetricPeriod.ALL, null, null, false, false);
        var d = new Document(p, 1, "制作", OffsetDateTime.now(), null, "全空间", List.of(), List.of(), List.of());
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ReportSnapshot(d, Collections.nCopies(ReportSnapshot.MAX_ROWS + 1, id)));
        assertThat(Feedback.RESOLVED.accepts(false, Feedback.CHECK_DATA)).isFalse();
        assertThat(Feedback.RESOLVED.accepts(true, Feedback.HELPFUL)).isFalse();
        assertThat(Feedback.RESOLVED.accepts(true, Feedback.CHECK_SCOPE)).isTrue();
    }
}
