package com.contentaiops.platform.importing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.importing.ImportCsvParser;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class ImportCsvParserTest {
    private final ImportCsvParser parser = new ImportCsvParser();

    @Test
    void parsesQuotedFieldsBomLineNumbersAndSkipsBlankLines() {
        String csv = "\uFEFFexternal_key,title,type_code,file_key,scenario_code,tags,source_label,license_ref,"
                + "valid_from,valid_to\r\n"
                + "IMP-001,\"手册, 第一版\",guide,manual.pdf,internal,\"topic.a;topic.b\",自制,LIC-001,2027-04-01,2027-04-30\r\n"
                + "\r\n"
                + "IMP-002,\"带\n换行 \"\"引用\"\"\",guide,b.pdf,internal,topic.c,自制,LIC-002,2027-04-01,2027-04-30\r\n";
        ImportCsvParser.ParsedCsv parsed = parser.parse(csv.getBytes(StandardCharsets.UTF_8), 10);

        assertEquals(
                List.of(
                        "external_key",
                        "title",
                        "type_code",
                        "file_key",
                        "scenario_code",
                        "tags",
                        "source_label",
                        "license_ref",
                        "valid_from",
                        "valid_to"),
                parsed.headers());
        assertEquals(2, parsed.records().size());
        assertEquals(2, parsed.records().get(0).rowNo());
        assertEquals("手册, 第一版", parsed.records().get(0).fields().get(1));
        assertEquals(4, parsed.records().get(1).rowNo());
        assertEquals("带\n换行 \"引用\"", parsed.records().get(1).fields().get(1));
    }

    @Test
    void acceptsLastRecordWithoutTrailingNewlineAndQuotedEmptyField() {
        String csv = "title,file_key\n\"\",a.pdf";
        ImportCsvParser.ParsedCsv parsed = parser.parse(csv.getBytes(StandardCharsets.UTF_8), 5);

        assertEquals(1, parsed.records().size());
        assertEquals(2, parsed.records().get(0).rowNo());
        assertEquals("", parsed.records().get(0).fields().get(0));
        assertEquals("a.pdf", parsed.records().get(0).fields().get(1));
    }

    @Test
    void rejectsUnterminatedQuoteWithStartingLine() {
        String csv = "title,file_key\n\"未闭合,file.pdf";
        ApplicationExceptions.BadRequest error = assertThrows(
                ApplicationExceptions.BadRequest.class, () -> parser.parse(csv.getBytes(StandardCharsets.UTF_8), 10));
        assertTrue(error.getMessage().contains("第 2 行"));
        assertTrue(error.getMessage().contains("引号未闭合"));
    }

    @Test
    void rejectsUnescapedQuoteAndCharactersAfterClosingQuote() {
        String unescaped = "title,file_key\na\"b,file.pdf";
        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> parser.parse(unescaped.getBytes(StandardCharsets.UTF_8), 10));
        String trailing = "title,file_key\n\"a\"x,file.pdf";
        ApplicationExceptions.BadRequest error = assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> parser.parse(trailing.getBytes(StandardCharsets.UTF_8), 10));
        assertTrue(error.getMessage().contains("引号格式错误"));
    }

    @Test
    void rejectsDuplicateOrEmptyHeadersAndMissingRows() {
        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> parser.parse("title,Title\na,b".getBytes(StandardCharsets.UTF_8), 10));
        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> parser.parse("title,,file_key\na,b,c".getBytes(StandardCharsets.UTF_8), 10));
        ApplicationExceptions.BadRequest emptyRows = assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> parser.parse("title,file_key\n\n".getBytes(StandardCharsets.UTF_8), 10));
        assertTrue(emptyRows.getMessage().contains("数据行"));
    }

    @Test
    void rejectsTooManyRowsAndNonUtf8OrBinaryContent() {
        String csv = "title,file_key\na,a.pdf\nb,b.pdf\n";
        ApplicationExceptions.BadRequest tooMany = assertThrows(
                ApplicationExceptions.BadRequest.class, () -> parser.parse(csv.getBytes(StandardCharsets.UTF_8), 1));
        assertTrue(tooMany.getMessage().contains("上限 1 行"));

        ApplicationExceptions.BadRequest nonUtf8 = assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> parser.parse(new byte[] {(byte) 0xFF, (byte) 0xFE, 'a'}, 10));
        assertTrue(nonUtf8.getMessage().contains("UTF-8"));

        ApplicationExceptions.BadRequest binary = assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> parser.parse("title\0file".getBytes(StandardCharsets.UTF_8), 10));
        assertTrue(binary.getMessage().contains("二进制"));
    }
}
