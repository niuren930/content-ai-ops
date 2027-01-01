package com.contentaiops.platform.infrastructure.preview;

import com.contentaiops.platform.domain.file.DocumentText;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

/** 只在受限子进程内解码，原始字节不直接交给外部识别引擎。 */
final class LocalOcr {
    /** 先核对画布上限，再降采样，避免解压大图耗尽内存。 */
    private static final long MAX_SOURCE_PIXELS = 40_000_000;
    /** 识别用的图像最长边，单位像素。 */
    private static final int EDGE = 2400;
    /** 以每点两像素渲染扫描页，避免过度放大原有栅格文字。 */
    private static final float PDF_SCALE = 2f;
    /** 单页进程预算，单位秒。 */
    private static final int PAGE_SECONDS = 10;
    /** 每页 TSV 最多读取的字节数。 */
    private static final int MAX_TSV = 2 * 1024 * 1024;
    /** 仅来自运维配置的固定命令和语言参数。 */
    private final List<String> command;
    /** 按原件页序拼接已规范化的正文。 */
    private final StringBuilder body = new StringBuilder();
    /** 首字符按 PostgreSQL 的 Unicode 码点计数，忽略无文字的页面。 */
    private final List<DocumentText.Page> pages = new ArrayList<>();
    /** 配置来自本机启动参数，不能由上传文件名或请求参数指定。 */
    LocalOcr(String executable, String languages) {
        command = List.of(executable, "stdin", "stdout", "-l", languages, "--psm", "6", "tsv");
    }
    /** 从扫描件前十页依次渲染灰度图，保持纵横比。 */
    DocumentText pdf(PDDocument pdf) throws IOException {
        var renderer = new PDFRenderer(pdf);
        renderer.setSubsamplingAllowed(true);
        int count = Math.min(pdf.getNumberOfPages(), DocumentText.OCR_PAGE_LIMIT);
        for (int page = 0; page < count; page++) {
            var bounds = pdf.getPage(page).getCropBox();
            float side = Math.max(bounds.getHeight(), bounds.getWidth());
            if (!Float.isFinite(side) || side <= 0) throw new IOException("扫描页尺寸无效");
            float scale = Math.min(PDF_SCALE, EDGE / side);
            append(page + 1, recognize(renderer.renderImage(page, scale, ImageType.GRAY)));
            if (body.length() > DocumentText.MAX_CHARACTERS) return result(true);
        }
        return result(count < pdf.getNumberOfPages());
    }
    /** 白名单图片只读第一帧，按尺寸预先采样，重新编码后不传递原始元数据。 */
    DocumentText image(byte[] input, String mime) throws IOException {
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(input))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new IOException("图片格式无效");
            var reader = readers.next();
            try {
                if (!mime.equals("image/" + reader.getFormatName().toLowerCase(Locale.ROOT)))
                    throw new IOException("图片类型不一致");
                reader.setInput(stream, true, true);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                if (w <= 0 || h <= 0 || (long) w * h > MAX_SOURCE_PIXELS || Math.max(w, h) > 32000)
                    return new DocumentText(DocumentText.Status.TOO_LARGE, "", true, List.of());
                var params = reader.getDefaultReadParam();
                int sample = Math.ceilDiv(Math.max(w, h), EDGE);
                params.setSourceSubsampling(sample, sample, 0, 0);
                append(1, recognize(reader.read(0, params)));
                return result(false);
            } finally {
                reader.dispose();
            }
        }
    }
    /** 逐页识别，限制本地命令并发、输入和输出，错误不带原文或路径。 */
    private String recognize(BufferedImage image) throws IOException {
        var builder = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().put("OMP_THREAD_LIMIT", "1");
        Process process = builder.start();
        var transfer = new FutureTask<String>(() -> {
            try (var input = process.getOutputStream()) {
                if (!ImageIO.write(image, "png", input)) throw new IOException("无法生成识别用图片");
            }
            try (var output = process.getInputStream()) {
                byte[] bytes = output.readNBytes(MAX_TSV + 1);
                if (bytes.length > MAX_TSV) throw new IOException("识别结果超限");
                return StandardCharsets.UTF_8
                        .newDecoder()
                        .decode(ByteBuffer.wrap(bytes))
                        .toString();
            }
        });
        Thread.startVirtualThread(transfer);
        try {
            if (!process.waitFor(PAGE_SECONDS, TimeUnit.SECONDS) || process.exitValue() != 0)
                throw new IOException("本机图像识别未完成");
            return transfer.get(1, TimeUnit.SECONDS);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IOException("图像识别已中止");
        } catch (ExecutionException | TimeoutException failure) {
            throw new IOException("读取图像识别结果失败");
        } finally {
            if (process.isAlive()) process.destroyForcibly();
            transfer.cancel(true);
            image.flush();
        }
    }
    /** 仅取词级记录。连续汉字按原顺序连接，英文词及不同文本行之间保留空格。 */
    void append(int page, String tsv) throws IOException {
        var lineReader = new BufferedReader(new StringReader(tsv));
        String header = lineReader.readLine();
        if (header == null || !header.endsWith("\tconf\ttext")) throw new IOException("识别引擎未返回词级结果");
        var text = new StringBuilder();
        double total = 0;
        int count = 0;
        String line, previous = "";
        while ((line = lineReader.readLine()) != null) {
            if (!line.startsWith("5\t")) continue;
            String[] columns = line.split("\t", 12);
            if (columns.length != 12) throw new IOException("识别记录缺少字段");
            String word = DocumentText.normalize(columns[11]);
            if (word.isEmpty()) continue;
            double score = Double.parseDouble(columns[10]);
            if (!Double.isFinite(score) || score < 0 || score > 100) throw new IOException("识别置信度无效");
            String row = columns[2] + "/" + columns[3] + "/" + columns[4];
            if (!text.isEmpty()
                    && (!previous.equals(row)
                            || !han(text.codePointBefore(text.length()))
                            || !han(word.codePointAt(0)))) text.append(' ');
            text.append(word);
            total += score;
            count++;
            previous = row;
        }
        if (count == 0) return;
        if (!body.isEmpty()) body.append(' ');
        int position = body.codePointCount(0, body.length()) + 1;
        if (position <= DocumentText.MAX_CHARACTERS)
            pages.add(new DocumentText.Page(page, position, (int) Math.round(total / count)));
        body.append(text);
    }
    /** 使用字符脚本判断汉字，兼容补充平面。 */
    private static boolean han(int code) {
        return Character.UnicodeScript.of(code) == Character.UnicodeScript.HAN;
    }
    /** 识别不到文字时保留尝试标记，避免后台反复选中同一空页。 */
    DocumentText result(boolean partial) {
        var text = DocumentText.extracted(body.toString(), partial);
        return new DocumentText(text.status(), text.body(), true, pages);
    }
}
