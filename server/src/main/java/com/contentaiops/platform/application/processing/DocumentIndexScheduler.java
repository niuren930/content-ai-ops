package com.contentaiops.platform.application.processing;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 单独调度正文解析，避免耗时文档阻塞扫描、上传恢复和到期留档。 */
@Component
@ConditionalOnProperty(
        name = "content-ai-ops.processing.scheduling-enabled",
        havingValue = "true",
        matchIfMissing = true)
public class DocumentIndexScheduler {
    /** 限制单轮处理量，取完后释放本批源元数据。 */
    private static final int BATCH_SIZE = 8;
    /** 提取和提交用例。 */
    private final DocumentIndexService service;
    /** 另由独立线程构建语义索引。 */
    private final SemanticIndexService semantic;
    /** 与定时调度分离，回归测试可手动触发。 */
    public DocumentIndexScheduler(DocumentIndexService service, SemanticIndexService semantic) {
        this.semantic = semantic;
        this.service = service;
    }
    /** 复用正文轮询间隔，关闭引擎时不访问数据库或模型。 */
    @Scheduled(
            scheduler = "semanticScheduler",
            fixedDelayString = "${content-ai-ops.processing.index-interval-ms:5000}")
    public void embed() {
        semantic.runBatch();
    }
    /** 空闲时每五秒检查一次，避免在无变化时频繁扫描文件目录。 */
    @Scheduled(
            scheduler = "textIndexScheduler",
            fixedDelayString = "${content-ai-ops.processing.index-interval-ms:5000}")
    public void poll() {
        service.runBatch(BATCH_SIZE);
    }
}
