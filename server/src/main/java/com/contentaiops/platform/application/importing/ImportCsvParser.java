package com.contentaiops.platform.application.importing;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * CSV 解析器：按 RFC 4180 风格解析 UTF-8 文本，保留每条记录的原始物理行号。
 *
 * <p>仅做结构解析与表头检查；字段业务校验和文件键匹配由导入预览器按行完成。引号未闭合、表头重复、非 UTF-8 或超过行数上限等结构性问题直接拒绝整个文件。
 */
@Component
public class ImportCsvParser {
    private static final int MAX_COLUMNS = 100;

    /** 解析后的原始记录：rowNo 为记录起始物理行号，fields 保持原始单元格文本。 */
    public record RawRecord(int rowNo, List<String> fields) {
        /** 复制字段列表，避免调用方修改解析结果。 */
        public RawRecord {
            fields = List.copyOf(fields);
        }
    }

    /** 解析结果：去空白后的表头与数据记录列表。 */
    public record ParsedCsv(List<String> headers, List<RawRecord> records) {
        /** 复制表头与记录列表。 */
        public ParsedCsv {
            headers = List.copyOf(headers);
            records = List.copyOf(records);
        }
    }

    /** 解析 CSV 字节内容；超过最大列数或行数时抛出参数错误。 */
    public ParsedCsv parse(byte[] content, int maxRows) {
        if (content == null || content.length == 0) {
            throw new ApplicationExceptions.BadRequest("CSV 文件内容不能为空");
        }
        String text = decodeUtf8(content);
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        if (text.indexOf('\0') >= 0) {
            throw new ApplicationExceptions.BadRequest("CSV 文件不能包含二进制内容");
        }
        List<RawRecord> records = tokenize(text);
        if (records.isEmpty()) {
            throw new ApplicationExceptions.BadRequest("CSV 文件缺少表头");
        }
        // 空白记录不参与数据计数但保留物理行号，首个非空记录作为表头，其余为数据行。
        List<String> headers = null;
        List<RawRecord> data = new ArrayList<>();
        for (RawRecord record : records) {
            if (isBlank(record.fields())) {
                continue;
            }
            if (headers == null) {
                headers = normalizeHeaders(record);
                continue;
            }
            data.add(record);
            if (data.size() > maxRows) {
                throw new ApplicationExceptions.BadRequest("CSV 数据行数超过上限 " + maxRows + " 行");
            }
        }
        if (headers == null) {
            throw new ApplicationExceptions.BadRequest("CSV 文件缺少表头");
        }
        if (data.isEmpty()) {
            throw new ApplicationExceptions.BadRequest("CSV 不包含可导入的数据行");
        }
        return new ParsedCsv(headers, data);
    }

    /** 严格按 UTF-8 解码，拒绝无法识别或不可映射的字节序列。 */
    private String decodeUtf8(byte[] content) {
        try {
            return StandardCharsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(content))
                    .toString();
        } catch (CharacterCodingException exception) {
            throw new ApplicationExceptions.BadRequest("CSV 文件必须为 UTF-8 编码的文本");
        }
    }

    /** 将文本按逗号、换行和双引号转义规则拆分为原始记录，并跟踪物理行号。 */
    private List<RawRecord> tokenize(String text) {
        List<RawRecord> records = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        // 状态机区分引号内、引号刚闭合与普通字段，按字符推进并同步维护物理行号。
        boolean inQuotes = false;
        boolean quoteClosed = false;
        boolean recordPending = false;
        int line = 1;
        int recordStartLine = 1;
        int index = 0;
        int length = text.length();
        while (index < length) {
            char current = text.charAt(index);
            if (inQuotes) {
                if (current == '"') {
                    if (index + 1 < length && text.charAt(index + 1) == '"') {
                        field.append('"');
                        index += 2;
                    } else {
                        inQuotes = false;
                        quoteClosed = true;
                        index++;
                    }
                    continue;
                }
                if (current == '\r') {
                    if (index + 1 < length && text.charAt(index + 1) == '\n') {
                        field.append("\r\n");
                        index += 2;
                    } else {
                        field.append('\r');
                        index++;
                    }
                    line++;
                    continue;
                }
                if (current == '\n') {
                    line++;
                }
                field.append(current);
                index++;
                continue;
            }
            if (quoteClosed) {
                if (current == ',') {
                    fields.add(field.toString());
                    field.setLength(0);
                    quoteClosed = false;
                    recordPending = true;
                    index++;
                    continue;
                }
                if (current == '\r' || current == '\n') {
                    fields.add(field.toString());
                    field.setLength(0);
                    quoteClosed = false;
                    records.add(new RawRecord(recordStartLine, fields));
                    fields = new ArrayList<>();
                    recordPending = false;
                    index = consumeLineBreak(text, index);
                    line++;
                    recordStartLine = line;
                    continue;
                }
                throw new ApplicationExceptions.BadRequest("CSV 第 " + line + " 行引号格式错误");
            }
            if (current == '"') {
                if (field.length() > 0) {
                    throw new ApplicationExceptions.BadRequest("CSV 第 " + line + " 行包含未转义的引号");
                }
                inQuotes = true;
                recordPending = true;
                index++;
                continue;
            }
            if (current == ',') {
                fields.add(field.toString());
                field.setLength(0);
                recordPending = true;
                index++;
                continue;
            }
            if (current == '\r' || current == '\n') {
                fields.add(field.toString());
                field.setLength(0);
                records.add(new RawRecord(recordStartLine, fields));
                fields = new ArrayList<>();
                recordPending = false;
                index = consumeLineBreak(text, index);
                line++;
                recordStartLine = line;
                continue;
            }
            field.append(current);
            recordPending = true;
            index++;
        }
        if (inQuotes) {
            throw new ApplicationExceptions.BadRequest("CSV 第 " + recordStartLine + " 行引号未闭合");
        }
        if (recordPending || field.length() > 0 || !fields.isEmpty() || quoteClosed) {
            fields.add(field.toString());
            records.add(new RawRecord(recordStartLine, fields));
        }
        return records;
    }

    /** 消费一个换行序列（CRLF、LF 或 CR）并返回下一字符下标。 */
    private int consumeLineBreak(String text, int index) {
        if (text.charAt(index) == '\r' && index + 1 < text.length() && text.charAt(index + 1) == '\n') {
            return index + 2;
        }
        return index + 1;
    }

    /** 判断记录是否全部为空白单元格。 */
    private boolean isBlank(List<String> fields) {
        for (String field : fields) {
            if (field != null && !field.trim().isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /** 校验表头非空、无重复列名且列数不超过上限。 */
    private List<String> normalizeHeaders(RawRecord headerRecord) {
        List<String> normalized = new ArrayList<>();
        // 表头按去空白、忽略大小写查重，避免后续字段映射出现歧义列。
        Set<String> seen = new HashSet<>();
        for (String raw : headerRecord.fields()) {
            String name = raw == null ? "" : raw.trim();
            if (name.isEmpty()) {
                throw new ApplicationExceptions.BadRequest("CSV 第 " + headerRecord.rowNo() + " 行表头存在空列名");
            }
            String lower = name.toLowerCase(Locale.ROOT);
            if (!seen.add(lower)) {
                throw new ApplicationExceptions.BadRequest("CSV 表头存在重复列名：" + name);
            }
            normalized.add(name);
        }
        if (normalized.size() > MAX_COLUMNS) {
            throw new ApplicationExceptions.BadRequest("CSV 列数超过上限 " + MAX_COLUMNS);
        }
        return normalized;
    }
}
