package com.contentaiops.platform.infrastructure.preview;

import com.contentaiops.platform.domain.file.DocumentText;
import java.io.*;
import java.nio.charset.StandardCharsets;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;

/** 在单独的限时 JVM 中提取 PDF 文字层和识别扫描件，不加载 Spring 容器，不读取外部附件。 */
public final class PdfTextProcess {
    /** 单个文件最多读取的页面数。 */
    private static final int MAX_PAGES = 500;
    /** 只作为子进程启动入口。 */
    private PdfTextProcess() {}
    /** 仅使用标准输入输出传递受限数据，不在命令行、日志或临时文件中留下正文。 */
    public static void main(String[] args) throws IOException {
        javax.imageio.ImageIO.setUseCache(false);
        var pipe = System.out;
        System.setOut(new PrintStream(OutputStream.nullOutputStream()));
        byte[] input = System.in.readNBytes(DocumentText.MAX_BYTES + 1);
        if (input.length > DocumentText.MAX_BYTES) throw new IOException("PDF 超出限制");
        LocalOcr ocr = args.length == 3 ? new LocalOcr(args[1], args[2]) : null;
        var result = DocumentText.IMAGES.contains(args[0]) && ocr != null
                ? ocr.image(input, args[0])
                : extractPdf(input, ocr);
        try (var response = new DataOutputStream(pipe)) {
            byte[] text = result.body().getBytes(StandardCharsets.UTF_8);
            response.writeUTF(result.status().name());
            response.writeBoolean(result.ocrAttempted());
            response.writeByte(result.pages().size());
            for (var page : result.pages()) {
                response.writeInt(page.page());
                response.writeInt(page.start());
                response.writeInt(page.confidence());
            }
            response.writeInt(text.length);
            response.write(text);
        }
    }
    /** 只有整份文档的可提取文字层为空才尝试识别，沿用 PDF 权限检查。 */
    private static DocumentText extractPdf(byte[] input, LocalOcr ocr) throws IOException {
        try (var pdf = Loader.loadPDF(input)) {
            if (pdf.isEncrypted() || !pdf.getCurrentAccessPermission().canExtractContent())
                throw new IOException("无法提取受保护的文档");
            var extractor = new PDFTextStripper();
            extractor.setEndPage(MAX_PAGES);
            var output = new LimitedText();
            boolean partial = pdf.getNumberOfPages() > MAX_PAGES;
            try {
                extractor.writeText(pdf, output);
            } catch (Full enough) {
                partial = true;
            }
            var nativeText = DocumentText.extracted(output.value.toString(), partial);
            return ocr != null && nativeText.status() == DocumentText.Status.EMPTY ? ocr.pdf(pdf) : nativeText;
        }
    }
    /** 正常达到输出上限时停止提取，区别于损坏 PDF。 */
    private static final class Full extends IOException {}
    /** 写入过程中限制文字输出，避免为超长文档构造完整字符串。 */
    private static final class LimitedText extends Writer {
        /** 最多保留一百万个 UTF-16 单元。 */
        private final StringBuilder value = new StringBuilder();
        /** 超过限额时保留完整的 Unicode 字符。 */
        @Override
        public void write(char[] data, int offset, int length) throws Full {
            int take = Math.min(DocumentText.MAX_CHARACTERS - value.length(), length);
            value.append(data, offset, take);
            if (take < length) {
                if (!value.isEmpty() && Character.isHighSurrogate(value.charAt(value.length() - 1)))
                    value.setLength(value.length() - 1);
                throw new Full();
            }
        }
        /** 内存写入无需刷新。 */
        @Override
        public void flush() {}
        /** 由进程结束时回收。 */
        @Override
        public void close() {}
    }
}
