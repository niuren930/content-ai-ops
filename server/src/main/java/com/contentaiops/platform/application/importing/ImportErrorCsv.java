package com.contentaiops.platform.application.importing;

import com.contentaiops.platform.domain.importing.ImportRow;
import com.contentaiops.platform.domain.importing.ImportRowResult;
import com.contentaiops.platform.domain.importing.ImportSuggestion;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

/** 输出 UTF-8 对账附件，仅包含可修复的行，不复制未映射列或正文。 */
final class ImportErrorCsv {
    /** 固定列顺序，首列保留源文件物理行号。 */
    private static final String HEADER = "\uFEFF原始行号,外部编号,标题,文件键,状态,错误码,说明,缺失字段,缺失证据,资产标识,版本标识,修复建议\r\n";

    /** 只提供无状态编码。 */
    private ImportErrorCsv() {}

    /** 预览用建议结果，确认后只看实际结果，主动跳过的行不再计为问题。 */
    static byte[] encode(List<ImportRow> rows) {
        var csv = new StringBuilder(HEADER);
        for (var row : rows) {
            boolean preview = row.resultStatus() == ImportRowResult.PENDING;
            boolean failed = preview
                    ? row.suggestedResult() == ImportSuggestion.FAILED
                    : row.resultStatus() == ImportRowResult.FAILED;
            boolean pending = preview
                    ? row.suggestedResult() == ImportSuggestion.PENDING_EVIDENCE
                    : row.resultStatus() == ImportRowResult.PENDING_EVIDENCE;
            if (!failed && !pending) continue;
            String code = preview ? row.validationCode() : row.resultCode();
            String message = preview ? row.validationMessage() : row.resultMessage();
            append(
                    csv,
                    row.rowNo(),
                    row.externalKey(),
                    row.title(),
                    row.fileKey(),
                    preview ? row.suggestedResult() : row.resultStatus(),
                    pending && code.isBlank() ? "PENDING_EVIDENCE" : code,
                    pending && message.isBlank() ? "来源或许可证据不完整" : message,
                    String.join("、", row.missingFields()),
                    String.join("、", row.missingEvidence()),
                    row.resultAssetId(),
                    row.resultVersionId(),
                    pending ? "补齐来源及许可证据后再送审" : "按说明修正字段或核对上传批次内的文件键，再重新预览");
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    /** 对每个单元格包双引号并转义内嵌引号，保留逗号和换行。 */
    private static void append(StringBuilder csv, Object... fields) {
        for (int i = 0; i < fields.length; i++) {
            if (i > 0) csv.append(',');
            csv.append('"')
                    .append(safe(Objects.toString(fields[i], "")).replace("\"", "\"\""))
                    .append('"');
        }
        csv.append("\r\n");
    }

    /** 防止电子表格跳过前置空白、控制字符、字节序标记后执行半角或全角公式。 */
    static String safe(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if ("\t\r\n=+-@＝＋－＠".indexOf(ch) >= 0) return "'" + value;
            if (!Character.isWhitespace(ch)
                    && !Character.isSpaceChar(ch)
                    && !Character.isISOControl(ch)
                    && Character.getType(ch) != Character.FORMAT) break;
        }
        return value;
    }
}
