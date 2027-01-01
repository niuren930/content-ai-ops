package com.contentaiops.platform.application.processing;

import com.contentaiops.platform.application.file.TextIndexPolicy;
import com.contentaiops.platform.application.port.out.file.*;
import com.contentaiops.platform.domain.file.DocumentText;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** 解析不占用数据库事务，单个原件出错不影响其他文件或已完成的扫描任务。 */
@Service
public class DocumentIndexService {
    /** 不记录正文、文件名、存储键或解析库的原始错误。 */
    private static final Logger log = LoggerFactory.getLogger(DocumentIndexService.class);
    /** 待处理修订和条件写入端口。 */
    private final TextIndexRepository index;
    /** 只读本机存储。 */
    private final FileStorage storage;
    /** 受限文本提取。 */
    private final DocumentExtractor extractor;
    /** 可索引格式与查询端共享，不能绕过摘要检查预先调用解析器。 */
    private final TextIndexPolicy policy;
    /** 未指定附加能力时沿用原文档范围。 */
    public DocumentIndexService(TextIndexRepository index, FileStorage storage, DocumentExtractor extractor) {
        this(index, storage, extractor, new TextIndexPolicy(false));
    }
    /** 后台组件不接收用户输入的文件路径。 */
    @org.springframework.beans.factory.annotation.Autowired
    public DocumentIndexService(
            TextIndexRepository index, FileStorage storage, DocumentExtractor extractor, TextIndexPolicy policy) {
        this.policy = policy;
        this.index = index;
        this.storage = storage;
        this.extractor = extractor;
    }
    /** 先检查存储卷，避免整个卷失联时消耗文件级重试次数。 */
    public int runBatch(int limit) {
        if (!storage.readable()) return 0;
        int saved = 0;
        for (var source : index.pending(policy.formats(), limit)) {
            if (Thread.currentThread().isInterrupted()) break;
            DocumentText result;
            try {
                result = read(source);
            } catch (IOException | RuntimeException ex) {
                if (Thread.currentThread().isInterrupted() || !storage.readable()) break;
                result = DocumentText.failure(source.attempt());
                log.warn(
                        "event=text_extraction file_id={} attempt={} outcome={} error_type={}",
                        source.fileId(),
                        source.attempt(),
                        result.status(),
                        ex.getClass().getSimpleName());
            }
            saved += index.save(source, result);
        }
        return saved;
    }
    /** 读取上限以登记大小和实际字节双重限制，解析前复核扫描对应的摘要。 */
    private DocumentText read(TextIndexRepository.Source source) throws IOException {
        if (source.sizeBytes() > DocumentText.MAX_BYTES) return new DocumentText(DocumentText.Status.TOO_LARGE, "");
        byte[] bytes;
        try (var stream = storage.open(source.objectKey())) {
            bytes = stream.readNBytes(Math.toIntExact(source.sizeBytes()) + 1);
        }
        try {
            if (bytes.length != source.sizeBytes()
                    || !HexFormat.of()
                            .formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
                            .equals(source.sha256())) throw new IOException("原件与登记摘要不一致");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
        return extractor.extract(bytes, source.mime());
    }
}
