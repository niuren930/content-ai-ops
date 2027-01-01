package com.contentaiops.platform.application.report;

import com.contentaiops.platform.application.export.CsvCell;
import com.contentaiops.platform.domain.insights.ReportJob.Kind;
import com.contentaiops.platform.domain.insights.ReportSnapshot.Document;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;

/** 三种格式共用同一组有序单元格，不拼接可执行链接或 HTML 片段。 */
final class ReportFile {
    /** 仅提供无状态编码。 */
    private ReportFile() {}
    /** 每次按原版观察时间和完成时间导出，动态失效说明单独标出。 */
    static byte[] encode(Kind kind, UUID version, int number, OffsetDateTime generated, Document d, String warning) {
        var rows = new ArrayList<List<String>>();
        var p = d.parameters();
        rows.add(List.of("类别", "名称", "数值或说明", "分子", "分母", "单位", "口径或来源"));
        rows.add(line("报告", d.title(), "第 " + number + " 版", version));
        rows.add(line("模板", p.template(), "第 " + d.templateVersion() + " 版", p.sourceId()));
        rows.add(line("条件", "范围", d.scope(), d.batchId()));
        rows.add(line("条件", "明细", p.details() ? "含明细" : "仅汇总", p.unitId()));
        if (p.period() != null) rows.add(line("条件", "周期", p.period().name(), null));
        if (p.template().equals("core.usage")) rows.add(line("条件", "领取反馈", p.feedback() ? "包含处置统计" : "未包含", null));
        rows.add(line("时间", "观察", d.observedAt().toString(), null));
        rows.add(line("时间", "生成", generated.toString(), null));
        if (warning != null) rows.add(line("提示", "导出时", warning, null));
        for (var f : d.metrics()) {
            var m = f.metric();
            rows.add(List.of(
                    "指标",
                    f.label(),
                    m.value() == null ? m.reason() : m.value().toPlainString(),
                    Objects.toString(m.numerator(), ""),
                    Objects.toString(m.denominator(), ""),
                    switch (m.unit()) {
                        case "PERCENT" -> "%（" + f.unit() + "）";
                        case "MEAN" -> "次/单";
                        default -> f.unit();
                    },
                    m.key() + " v" + m.version()));
        }
        for (var note : d.notes()) rows.add(line("说明", "", note, null));
        for (var row : d.rows()) rows.add(line("明细", row.label(), row.detail(), row.sourceId()));
        var out = new StringBuilder();
        if (kind == Kind.CSV) out.append('\uFEFF');
        if (kind == Kind.HTML)
            out.append(
                    "<!doctype html><html lang=zh-CN><meta charset=utf-8><meta http-equiv=Content-Security-Policy content=\"default-src 'none'; style-src 'unsafe-inline'\"><title>运营报告</title><style>body{font:16px/1.6 system-ui;margin:3%}table{border-collapse:collapse}td,th{padding:.6em;border:1px solid #acc;overflow-wrap:anywhere}th{background:#eff7f5}</style><table>");
        for (var row : rows) {
            switch (kind) {
                case HTML -> {
                    String tag = row == rows.getFirst() ? "th" : "td";
                    out.append("<tr>");
                    for (var cell : row)
                        out.append('<')
                                .append(tag)
                                .append('>')
                                .append(html(cell))
                                .append("</")
                                .append(tag)
                                .append('>');
                    out.append("</tr>");
                }
                case MARKDOWN -> {
                    out.append("| ")
                            .append(row.stream().map(ReportFile::markdown).collect(Collectors.joining(" | ")))
                            .append(" |\n");
                    if (row == rows.getFirst()) out.append("|---|---|---|---|---|---|---|\n");
                }
                case CSV -> out.append(row.stream()
                                .map(x -> "\"" + CsvCell.safe(x).replace("\"", "\"\"") + "\"")
                                .collect(Collectors.joining(",")))
                        .append("\r\n");
                default -> throw new IllegalArgumentException("不支持的导出格式");
            }
        }
        if (kind == Kind.HTML) out.append("</table></html>");
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }
    /** 文本明细维持和指标相同的列数。 */
    private static List<String> line(String category, String label, String value, UUID id) {
        return List.of(category, label, value, "", "", "", Objects.toString(id, ""));
    }
    /** 只写入 HTML 文本节点。 */
    private static String html(String value) {
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
    /** 行内代码隔离自动链接，替换可能结束代码的符号和行界。 */
    private static String markdown(String value) {
        return value.isEmpty()
                ? ""
                : "`"
                        + value.replace('`', '｀')
                                .replace('|', '｜')
                                .replace('<', '＜')
                                .replace('>', '＞')
                                .replaceAll("\\R", " ")
                        + "`";
    }
}
