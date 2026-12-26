package com.contentaiops.platform.application.upload;

import com.contentaiops.platform.domain.file.ContentFile;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import org.springframework.stereotype.Component;

/**
 * 上传内容预检器：根据文件内容探测 MIME、检查加密与声明类型一致性。
 *
 * <p>该实现覆盖默认白名单扩展名，不依赖外部命令；未识别的扩展名由调用方按不支持处理。
 */
@Component
public class UploadPrechecker {
    /** 预检结论：通过、确定性失败或隔离待处置。 */
    public enum Outcome {
        PASSED,
        FAILED,
        QUARANTINED
    }

    /** 预检结果：包含规范 MIME、探测 MIME 及失败/隔离原因。 */
    public record Result(
            Outcome outcome,
            String detectedMimeType,
            String canonicalMimeType,
            String failureCode,
            String failureReason) {
        /** 构造通过结果。 */
        static Result passed(String detectedMimeType, String canonicalMimeType) {
            return new Result(Outcome.PASSED, detectedMimeType, canonicalMimeType, "", "");
        }

        /** 构造隔离结果。 */
        static Result quarantined(String detectedMimeType, String failureCode, String failureReason) {
            return new Result(Outcome.QUARANTINED, detectedMimeType, "", failureCode, failureReason);
        }
    }

    private static final String PDF = "application/pdf";
    private static final String PNG = "image/png";
    private static final String JPEG = "image/jpeg";
    private static final String MP4 = "video/mp4";
    private static final String MP3 = "audio/mpeg";
    private static final String TEXT_PLAIN = "text/plain";
    private static final String TEXT_MARKDOWN = "text/markdown";
    private static final String TEXT_CSV = "text/csv";
    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String PPTX = "application/vnd.openxmlformats-officedocument.presentationml.presentation";
    private static final String OCTET_STREAM = "application/octet-stream";
    private static final String OLE_STORAGE = "application/x-ole-storage";
    private static final int HEADER_SIZE = 8192;
    private static final Map<String, String> MIME_BY_EXTENSION = Map.ofEntries(
            Map.entry("pdf", PDF),
            Map.entry("docx", DOCX),
            Map.entry("xlsx", XLSX),
            Map.entry("pptx", PPTX),
            Map.entry("txt", TEXT_PLAIN),
            Map.entry("md", TEXT_MARKDOWN),
            Map.entry("csv", TEXT_CSV),
            Map.entry("png", PNG),
            Map.entry("jpg", JPEG),
            Map.entry("jpeg", JPEG),
            Map.entry("mp4", MP4),
            Map.entry("mp3", MP3));
    private static final Set<String> OFFICE_EXTENSIONS = Set.of("docx", "xlsx", "pptx");
    private static final Set<String> TEXT_EXTENSIONS = Set.of("txt", "md", "csv");
    private static final Set<String> JPEG_ALIASES = Set.of(JPEG, "image/jpg", "image/pjpeg");
    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PNG_MAGIC = new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
    private static final byte[] ZIP_MAGICS = new byte[] {0x50, 0x4B};
    private static final byte[] OLE_MAGIC =
            new byte[] {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};
    private static final byte[] PDF_ENCRYPT_TOKEN = "/Encrypt".getBytes(StandardCharsets.US_ASCII);

    /** 判断预检器是否内置支持指定扩展名。 */
    public boolean supports(String extension) {
        return extension != null && MIME_BY_EXTENSION.containsKey(extension.toLowerCase(Locale.ROOT));
    }

    /** 返回预检器内置支持的扩展名集合。 */
    public Set<String> supportedExtensions() {
        return MIME_BY_EXTENSION.keySet();
    }

    /** 对暂存文件执行内容探测、加密检查与声明 MIME 一致性检查。 */
    public Result check(String extension, String declaredMimeType, Path content) {
        String ext = extension == null ? "" : extension.trim().toLowerCase(Locale.ROOT);
        String expected = MIME_BY_EXTENSION.get(ext);
        if (expected == null) {
            return new Result(Outcome.FAILED, "", "", "UNSUPPORTED_EXTENSION", "不支持的文件扩展名：" + ext);
        }
        try {
            byte[] header = readHeader(content);
            Result detection = detect(ext, expected, content, header);
            if (detection.outcome() != Outcome.PASSED) {
                return detection;
            }
            if (!declaredCompatible(declaredMimeType, detection.canonicalMimeType(), ext)) {
                String declared = ContentFile.normalizeMimeType(declaredMimeType);
                return Result.quarantined(
                        detection.detectedMimeType(),
                        "MIME_MISMATCH",
                        "客户端声明类型 " + declared + " 与实际内容类型 " + detection.canonicalMimeType() + " 不一致");
            }
            return Result.passed(detection.detectedMimeType(), detection.canonicalMimeType());
        } catch (IOException exception) {
            return Result.quarantined("", "CORRUPT_FILE", "文件无法读取或已损坏，无法完成预检");
        }
    }

    /** 读取文件头若干字节用于类型探测。 */
    private byte[] readHeader(Path content) throws IOException {
        try (InputStream input = Files.newInputStream(content)) {
            return input.readNBytes(HEADER_SIZE);
        }
    }

    /** 根据文件头和容器结构识别实际类型，并核对是否与扩展名匹配。 */
    private Result detect(String ext, String expected, Path content, byte[] header) throws IOException {
        if (startsWith(header, PDF_MAGIC)) {
            if (hasPdfEncryptReference(content)) {
                return Result.quarantined(PDF, "ENCRYPTED_FILE", "PDF 文件已加密，无法完成预检");
            }
            return matchExtension(ext, expected, PDF, "PDF 文档");
        }
        if (startsWith(header, PNG_MAGIC)) {
            return matchExtension(ext, expected, PNG, "PNG 图片");
        }
        if (isJpeg(header)) {
            return matchExtension(ext, expected, JPEG, "JPEG 图片");
        }
        if (isZip(header)) {
            if (!OFFICE_EXTENSIONS.contains(ext)) {
                return mismatch(ext, expected, "application/zip");
            }
            return inspectOfficeZip(ext, expected, content);
        }
        if (startsWith(header, OLE_MAGIC)) {
            if (OFFICE_EXTENSIONS.contains(ext)) {
                return Result.quarantined(OLE_STORAGE, "ENCRYPTED_FILE", "文件疑似已加密或为旧版二进制 Office 格式，无法完成预检");
            }
            return mismatch(ext, expected, OLE_STORAGE);
        }
        if (isMp4(header)) {
            return matchExtension(ext, expected, MP4, "MP4 视频");
        }
        if (isMp3(header)) {
            return matchExtension(ext, expected, MP3, "MP3 音频");
        }
        if (TEXT_EXTENSIONS.contains(ext)) {
            if (looksLikeText(header)) {
                return Result.passed(expected, expected);
            }
            return Result.quarantined("", "MIME_MISMATCH", "文件内容不是有效的 UTF-8 文本，与扩展名 ." + ext + " 不一致");
        }
        return Result.quarantined(OCTET_STREAM, "MIME_MISMATCH", "文件内容与扩展名 ." + ext + " 不一致，无法识别为 " + expected);
    }

    /** 内容类型与扩展名期望一致时返回通过，否则返回类型不一致隔离结果。 */
    private Result matchExtension(String ext, String expected, String detected, String label) {
        if (expected.equals(detected)) {
            return Result.passed(detected, expected);
        }
        return Result.quarantined(
                detected, "MIME_MISMATCH", "文件内容与扩展名 ." + ext + " 不一致：实际内容为" + label + "（" + detected + "）");
    }

    /** 构造内容与扩展名不匹配的隔离结果。 */
    private Result mismatch(String ext, String expected, String detected) {
        return Result.quarantined(
                detected, "MIME_MISMATCH", "文件内容与扩展名 ." + ext + " 不一致（预期 " + expected + "，实际 " + detected + "）");
    }

    /** 检查 Office 压缩容器：识别加密条目、损坏结构及文档类型是否与扩展名一致。 */
    private Result inspectOfficeZip(String ext, String expected, Path content) {
        boolean hasWord = false;
        boolean hasExcel = false;
        boolean hasPowerPoint = false;
        boolean readAnyEntry = false;
        try (ZipFile zip = new ZipFile(content.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!entry.isDirectory() && !readAnyEntry) {
                    try (InputStream input = zip.getInputStream(entry)) {
                        input.read();
                    } catch (ZipException exception) {
                        String message = exception.getMessage() == null
                                ? ""
                                : exception.getMessage().toLowerCase(Locale.ROOT);
                        if (message.contains("encrypt")) {
                            return Result.quarantined("application/zip", "ENCRYPTED_FILE", "Office 文档已加密，无法完成预检");
                        }
                        return Result.quarantined("application/zip", "CORRUPT_FILE", "文件压缩结构损坏或无法读取");
                    }
                    readAnyEntry = true;
                }
                String name = entry.getName();
                if (name.startsWith("word/")) {
                    hasWord = true;
                } else if (name.startsWith("xl/")) {
                    hasExcel = true;
                } else if (name.startsWith("ppt/")) {
                    hasPowerPoint = true;
                }
            }
        } catch (IOException exception) {
            return Result.quarantined("application/zip", "CORRUPT_FILE", "文件压缩结构损坏或无法读取");
        }
        if (!readAnyEntry) {
            return Result.quarantined("application/zip", "CORRUPT_FILE", "压缩容器为空，不是有效的 Office 文档");
        }
        boolean matches = ("docx".equals(ext) && hasWord)
                || ("xlsx".equals(ext) && hasExcel)
                || ("pptx".equals(ext) && hasPowerPoint);
        if (matches) {
            return Result.passed(expected, expected);
        }
        return Result.quarantined(
                "application/zip", "MIME_MISMATCH", "文件内容与扩展名 ." + ext + " 不一致：压缩容器结构不是对应的 Office 文档");
    }

    /** 判断客户端声明 MIME 是否与服务端探测结果兼容；缺省或二进制流视为未声明。 */
    private boolean declaredCompatible(String declaredRaw, String canonical, String ext) {
        if (declaredRaw == null || declaredRaw.isBlank()) {
            return true;
        }
        String declared = ContentFile.normalizeMimeType(declaredRaw);
        if (OCTET_STREAM.equals(declared) || declared.equals(canonical)) {
            return true;
        }
        if (JPEG.equals(canonical)) {
            return JPEG_ALIASES.contains(declared);
        }
        if (TEXT_EXTENSIONS.contains(ext)) {
            return declared.startsWith("text/");
        }
        return false;
    }

    /** 判断文件头是否以指定魔数开头。 */
    private boolean startsWith(byte[] header, byte[] magic) {
        if (header.length < magic.length) {
            return false;
        }
        for (int index = 0; index < magic.length; index++) {
            if (header[index] != magic[index]) {
                return false;
            }
        }
        return true;
    }

    /** 判断 JPEG 魔数。 */
    private boolean isJpeg(byte[] header) {
        return header.length >= 3
                && (header[0] & 0xFF) == 0xFF
                && (header[1] & 0xFF) == 0xD8
                && (header[2] & 0xFF) == 0xFF;
    }

    /** 判断 ZIP 容器魔数。 */
    private boolean isZip(byte[] header) {
        return header.length >= ZIP_MAGICS.length && header[0] == ZIP_MAGICS[0] && header[1] == ZIP_MAGICS[1];
    }

    /** 判断 MP4 容器：第 5 至 8 字节为 ftyp。 */
    private boolean isMp4(byte[] header) {
        return header.length >= 8 && header[4] == 'f' && header[5] == 't' && header[6] == 'y' && header[7] == 'p';
    }

    /** 判断 MP3：ID3 标签头或帧同步头。 */
    private boolean isMp3(byte[] header) {
        if (header.length >= 3 && header[0] == 'I' && header[1] == 'D' && header[2] == '3') {
            return true;
        }
        return header.length >= 2 && (header[0] & 0xFF) == 0xFF && (header[1] & 0xE0) == 0xE0;
    }

    /** 文本文件应不含 NUL 和异常控制字符，且可按 UTF-8 解码；允许文件头 8192 字节截断造成的末尾不完整字符。 */
    private boolean looksLikeText(byte[] header) {
        for (byte value : header) {
            int unsigned = value & 0xFF;
            if (unsigned == 0) {
                return false;
            }
            if (unsigned < 0x09 || (unsigned > 0x0D && unsigned < 0x20 && unsigned != 0x1B)) {
                return false;
            }
        }
        return isValidUtf8(header, header.length == HEADER_SIZE);
    }

    /** 严格解码 UTF-8；当头部被截断时仅容忍位于缓冲区末尾且不超过 3 字节的不完整多字节序列。 */
    private boolean isValidUtf8(byte[] data, boolean truncatedTail) {
        CharsetDecoder decoder = StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        ByteBuffer input = ByteBuffer.wrap(data);
        CharBuffer output = CharBuffer.allocate(data.length);
        CoderResult result = decoder.decode(input, output, true);
        if (result.isUnderflow()) {
            return true;
        }
        return truncatedTail
                && result.isMalformed()
                && result.length() <= 3
                && input.position() + result.length() == data.length;
    }

    /**
     * 判断 PDF 是否通过 /Encrypt 字典引用加密。
     *
     * <p>只接受独立名称 /Encrypt 后紧跟间接引用（n n R）或字典起始（&lt;&lt;），避免把正文、注释中的
     * 字面量或 /Encrypted 等更长名称误判为加密；文件大小受上传策略限制，按字节读取检查。
     */
    private boolean hasPdfEncryptReference(Path content) throws IOException {
        byte[] data = Files.readAllBytes(content);
        byte[] token = PDF_ENCRYPT_TOKEN;
        int searchFrom = 0;
        while (searchFrom <= data.length - token.length) {
            int index = indexOf(data, token, searchFrom);
            if (index < 0) {
                return false;
            }
            searchFrom = index + token.length;
            if (index > 0 && !isPdfDelimiter(data[index - 1])) {
                continue;
            }
            int cursor = index + token.length;
            if (cursor >= data.length) {
                continue;
            }
            if (!isPdfWhitespace(data[cursor]) && !isPdfDelimiter(data[cursor]) && data[cursor] != '<') {
                continue;
            }
            while (cursor < data.length && isPdfWhitespace(data[cursor])) {
                cursor++;
            }
            if (cursor >= data.length) {
                continue;
            }
            if (data[cursor] == '<' && cursor + 1 < data.length && data[cursor + 1] == '<') {
                return true;
            }
            int firstDigits = skipDigits(data, cursor);
            if (firstDigits == cursor) {
                continue;
            }
            int firstSpace = skipPdfWhitespace(data, firstDigits);
            if (firstSpace == firstDigits) {
                continue;
            }
            int secondDigits = skipDigits(data, firstSpace);
            if (secondDigits == firstSpace) {
                continue;
            }
            int secondSpace = skipPdfWhitespace(data, secondDigits);
            if (secondSpace == secondDigits) {
                continue;
            }
            if (secondSpace < data.length
                    && data[secondSpace] == 'R'
                    && (secondSpace + 1 == data.length || isPdfDelimiter(data[secondSpace + 1]))) {
                return true;
            }
        }
        return false;
    }

    /** 在字节数组指定起点后查找完整 ASCII 标记。 */
    private int indexOf(byte[] data, byte[] token, int from) {
        outer:
        for (int start = from; start <= data.length - token.length; start++) {
            for (int offset = 0; offset < token.length; offset++) {
                if (data[start + offset] != token[offset]) {
                    continue outer;
                }
            }
            return start;
        }
        return -1;
    }

    /** 判断 PDF 空白字节（规范第 7.2 节）。 */
    private boolean isPdfWhitespace(byte value) {
        return value == 0 || value == 9 || value == 10 || value == 12 || value == 13 || value == 32;
    }

    /** 判断 PDF 分隔符或空白，用于确认名称边界。 */
    private boolean isPdfDelimiter(byte value) {
        return isPdfWhitespace(value)
                || value == '('
                || value == ')'
                || value == '<'
                || value == '>'
                || value == '['
                || value == ']'
                || value == '{'
                || value == '}'
                || value == '/'
                || value == '%';
    }

    /** 跳过连续数字字节。 */
    private int skipDigits(byte[] data, int index) {
        int cursor = index;
        while (cursor < data.length && data[cursor] >= '0' && data[cursor] <= '9') {
            cursor++;
        }
        return cursor;
    }

    /** 跳过连续 PDF 空白字节。 */
    private int skipPdfWhitespace(byte[] data, int index) {
        int cursor = index;
        while (cursor < data.length && isPdfWhitespace(data[cursor])) {
            cursor++;
        }
        return cursor;
    }
}
