package com.contentaiops.platform.infrastructure.preview;

import com.contentaiops.platform.application.port.out.file.DocumentExtractor;
import com.contentaiops.platform.domain.file.DocumentText;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.stereotype.Component;

/** 文档只在本机提取。文本使用严格 UTF-8，Office 只读白名单部件，PDF 单独限制时间与内存。 */
@Component
public class LocalDocumentExtractor implements DocumentExtractor {
    /** 本地 OCR 由部署者选择启用，默认不依赖外部命令。 */
    private final boolean ocr;
    /** 系统管理员指定的本机 Tesseract 绝对路径。 */
    private final String executable;
    /** 已安装的语言包组合，禁止传递命令行选项。 */
    private final String languages;
    /** 普通文档测试与未启用识别的默认配置。 */
    public LocalDocumentExtractor() {
        this(
                new com.contentaiops.platform.application.file.TextIndexPolicy(false),
                "/usr/bin/tesseract",
                "chi_sim+eng");
    }
    /** 启用时尽早提示路径或语言配置错误，不能将部署异常误报为无文字。 */
    @org.springframework.beans.factory.annotation.Autowired
    public LocalDocumentExtractor(
            com.contentaiops.platform.application.file.TextIndexPolicy policy,
            @org.springframework.beans.factory.annotation.Value(
                            "${content-ai-ops.processing.ocr-executable:/usr/bin/tesseract}")
                    String executable,
            @org.springframework.beans.factory.annotation.Value(
                            "${content-ai-ops.processing.ocr-languages:chi_sim+eng}")
                    String languages) {
        this.ocr = policy.ocr();
        this.executable = executable;
        this.languages = languages;
        if (ocr
                && (!Path.of(executable).isAbsolute()
                        || !java.nio.file.Files.isRegularFile(Path.of(executable))
                        || !java.nio.file.Files.isExecutable(Path.of(executable))
                        || !languages.matches("[A-Za-z0-9_]{1,32}([+][A-Za-z0-9_]{1,32}){0,4}")))
            throw new IllegalArgumentException("请检查 OCR 可执行文件的绝对路径和语言包配置");
    }
    /** 含图像识别时的文件总预算，单位秒。 */
    private static final int OCR_TIMEOUT_SECONDS = 60;
    /** 子进程启动、读写及解析共用的时间预算，单位秒。 */
    private static final int PDF_TIMEOUT_SECONDS = 20;
    /** UTF-8 编码单个字符至多四字节。 */
    private static final int MAX_OUTPUT_BYTES = 4 * DocumentText.MAX_CHARACTERS;
    /** 不将任何未知格式作为文本解析。 */
    @Override
    public DocumentText extract(byte[] source, String mime) throws IOException {
        if (!DocumentText.formats(ocr).contains(mime) || source.length > DocumentText.MAX_BYTES)
            throw new IOException("文档不在索引范围内");
        if (mime.startsWith("text/")) {
            var decoded = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(source));
            int limit = Math.min(decoded.length(), DocumentText.MAX_CHARACTERS + 1);
            if (limit > 0 && Character.isHighSurrogate(decoded.charAt(limit - 1))) limit--;
            return DocumentText.extracted(decoded.subSequence(0, limit).toString(), decoded.length() > limit);
        }
        if (mime.equals("application/pdf") || DocumentText.IMAGES.contains(mime)) return isolated(source, mime);
        return OfficeText.index(new ByteArrayInputStream(source), mime);
    }
    /** 打包服务使用 Spring Boot 类加载器，源码运行和测试使用当前类路径。子进程不继承业务环境变量。 */
    private Process start(String mime) throws IOException {
        String worker = PdfTextProcess.class.getName();
        String classpath = System.getProperty("java.class.path");
        boolean packaged = LocalDocumentExtractor.class
                .getResource("LocalDocumentExtractor.class")
                .toString()
                .contains("BOOT-INF/classes");
        var command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx192m",
                "-XX:MaxDirectMemorySize=48m",
                "-XX:+ExitOnOutOfMemoryError",
                "-Djava.awt.headless=true",
                "-cp",
                classpath));
        if (packaged) {
            command.add("-Dloader.main=" + worker);
            command.add("org.springframework.boot.loader.launch.PropertiesLauncher");
        } else command.add(worker);
        command.add(mime);
        if (ocr) {
            command.add(executable);
            command.add(languages);
        }
        var builder = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().keySet().retainAll(Set.of("SystemRoot", "LANG", "LC_ALL", "TMP", "TEMP", "TMPDIR"));
        return builder.start();
    }
    /** 同时限制标准输入、输出大小和子进程运行时长，异常时强制回收子进程。 */
    private DocumentText isolated(byte[] source, String mime) throws IOException {
        Process process = start(mime);
        var transfer = new FutureTask<DocumentText>(() -> {
            try (var input = process.getOutputStream()) {
                input.write(source);
            }
            try (var output = new DataInputStream(process.getInputStream())) {
                var status = DocumentText.Status.valueOf(output.readUTF());
                boolean attempted = output.readBoolean();
                int count = output.readUnsignedByte();
                if (count > DocumentText.OCR_PAGE_LIMIT) throw new IOException("扫描页数量无效");
                var pages = new ArrayList<DocumentText.Page>();
                for (int i = 0; i < count; i++)
                    pages.add(new DocumentText.Page(output.readInt(), output.readInt(), output.readInt()));
                int size = output.readInt();
                if (size < 0 || size > MAX_OUTPUT_BYTES) throw new IOException("解析输出长度无效");
                byte[] body = new byte[size];
                output.readFully(body);
                return new DocumentText(status, new String(body, StandardCharsets.UTF_8), attempted, pages);
            }
        });
        Thread.startVirtualThread(transfer);
        try {
            if (!process.waitFor(ocr ? OCR_TIMEOUT_SECONDS : PDF_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    || process.exitValue() != 0) throw new IOException("文档解析未完成");
            return transfer.get(1, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("文档解析已取消");
        } catch (ExecutionException | TimeoutException failure) {
            throw new IOException("文档无有效文字结果");
        } finally {
            if (process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
            transfer.cancel(true);
        }
    }
}
