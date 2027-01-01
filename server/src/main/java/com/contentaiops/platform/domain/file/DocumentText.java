package com.contentaiops.platform.domain.file;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * 受保护的正文派生结果，不能代替原件或作为授权来源。
 * @param status 提取状态
 * @param body 规范化的纯文本，非成功状态只能为空串
 * @param ocrAttempted 是否尝试了本地图像识别，避免空扫描件重复入队
 * @param pages 识别文字的页码、位置和置信度，普通文字层为空
 */
public record DocumentText(Status status, String body, boolean ocrAttempted, java.util.List<Page> pages) {
    /** OCR 仅补充预检支持的两种图片以及无文字层 PDF。 */
    public static final Set<String> IMAGES = Set.of("image/jpeg", "image/png");
    /** 单份扫描件最多识别前十页。 */
    public static final int OCR_PAGE_LIMIT = 10;
    /** 规范化正文中每个有文字的扫描页。
     * @param page 原件页码，从 1 开始
     * @param start 首字符位置，从 1 开始，单位为 Unicode 码点
     * @param confidence 词级置信度均值，范围为 0 至 100
     */
    public record Page(int page, int start, int confidence) {
        /** 缺失、越界的定位信息不能充当可靠的原件引用。 */
        public Page {
            if (page < 1 || page > OCR_PAGE_LIMIT || start < 1 || confidence < 0 || confidence > 100)
                throw new IllegalArgumentException("扫描页定位信息无效");
        }
    }
    /** 普通文档没有 OCR 元数据。 */
    public DocumentText(Status status, String body) {
        this(status, body, false, java.util.List.of());
    }
    /** 关闭识别时只保留原有文档格式。 */
    public static Set<String> formats(boolean ocr) {
        if (!ocr) return FORMATS;
        var formats = new java.util.HashSet<>(FORMATS);
        formats.addAll(IMAGES);
        return Set.copyOf(formats);
    }
    /** 单个原件最多索引的 Unicode 字符数。 */
    public static final int MAX_CHARACTERS = 1_000_000;
    /** 原件和派生字节的内存边界，超过时跳过正文解析。 */
    public static final int MAX_BYTES = 32 * 1024 * 1024;
    /** 每个原件修订最多提取三次，归档或重新扫描后重新计算。 */
    public static final int MAX_ATTEMPTS = 3;
    /** 用户输入与原文使用相同的空白、控制字符和零字节处理。 */
    private static final Pattern SPACE = Pattern.compile("[\\s\\p{Z}\\p{Cc}]+", Pattern.UNICODE_CHARACTER_CLASS);
    /** 已按上传预检口径识别的文本和文档。 */
    public static final Set<String> FORMATS = Set.of(
            "text/plain",
            "text/markdown",
            "text/csv",
            "application/pdf",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation");
    /** 与数据库状态约束一致，避免错误状态返回部分正文。 */
    public DocumentText {
        pages = java.util.List.copyOf(pages);
        if (status == null
                || body == null
                || body.codePointCount(0, body.length()) > MAX_CHARACTERS
                || (!ocrAttempted && !pages.isEmpty())
                || (ocrAttempted && pages.isEmpty() != body.isEmpty())
                || (status == Status.READY || status == Status.PARTIAL) == body.isEmpty())
            throw new IllegalArgumentException("正文状态与提取结果不一致");
        int lastPage = 0, lastStart = 0;
        int length = body.codePointCount(0, body.length());
        for (var page : pages) {
            if (page.page() <= lastPage
                    || page.start() <= lastStart
                    || page.start() > length
                    || (lastPage == 0 && page.start() != 1)) throw new IllegalArgumentException("扫描页位置与正文不一致");
            lastPage = page.page();
            lastStart = page.start();
        }
    }
    /** 提取结果与故障状态不影响文件扫描或正常取用。 */
    public enum Status {
        /** 可检索。 */
        READY,
        /** 正文或页数已截断。 */
        PARTIAL,
        /** 未提取到文字。 */
        EMPTY,
        /** 文件超过处理上限。 */
        TOO_LARGE,
        /** 失败后待重试。 */
        RETRY,
        /** 达到重试上限。 */
        FAILED
    }
    /** 统一空白以支持跨行短语，不解析正则或查询语法。 */
    public static String normalize(String input) {
        return SPACE.matcher(input).replaceAll(" ").strip();
    }
    /** 规范化并按完整字符截取，保留格式解析器报告的部分提取标记。 */
    public static DocumentText extracted(String text, boolean partial) {
        String clean = normalize(text);
        if (clean.isEmpty()) return new DocumentText(Status.EMPTY, "");
        if (clean.codePointCount(0, clean.length()) > MAX_CHARACTERS) {
            clean = clean.substring(0, clean.offsetByCodePoints(0, MAX_CHARACTERS));
            partial = true;
        }
        return new DocumentText(partial ? Status.PARTIAL : Status.READY, clean);
    }
    /** 已达到重试上限的失败项不再占用后续处理机会。 */
    public static DocumentText failure(int attempt) {
        return new DocumentText(attempt >= MAX_ATTEMPTS ? Status.FAILED : Status.RETRY, "");
    }
}
