package com.contentaiops.platform.interfaces.rest.system;

import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.system.dto.HealthResponse;
import java.time.OffsetDateTime;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 服务健康检查 HTTP 适配器。 */
@RestController
@RequestMapping("/api/v1")
public class HealthController {
    private final String version;
    /** 仅公开引擎类型，禁止泄露部署地址。 */
    private final String scanner;
    /** 仅向界面声明整理模式，不公开推理地址或模型参数。 */
    private final String metadataMode;
    /** 仅公开向量索引与语义检索的部署开关。 */
    private final boolean embeddingEnabled;
    /** 区分调度关闭与等待处理。 */
    private final boolean processingEnabled;

    /** 注入应用版本号，供健康检查响应展示。 */
    public HealthController(
            @Value("${info.app.version:0.1.0-SNAPSHOT}") String version,
            @Value("${content-ai-ops.security.scanner:signature}") String scanner,
            @Value("${content-ai-ops.embedding.enabled:false}") boolean embeddingEnabled,
            @Value("${content-ai-ops.metadata.mode:OFF}") String metadataMode,
            @Value("${content-ai-ops.processing.scheduling-enabled:true}") boolean processingEnabled) {
        this.metadataMode = metadataMode.toUpperCase(java.util.Locale.ROOT);
        this.embeddingEnabled = embeddingEnabled;
        this.version = version;
        this.scanner = scanner;
        this.processingEnabled = processingEnabled;
    }

    /** 返回服务运行状态、版本和当前时间。 */
    @GetMapping("/health")
    public ApiResponse<HealthResponse> health() {
        return ApiResponse.success(new HealthResponse(
                "content-ai-ops-api",
                "UP",
                version,
                OffsetDateTime.now(),
                scanner,
                processingEnabled,
                metadataMode,
                embeddingEnabled));
    }
}
