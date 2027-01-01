package com.contentaiops.platform.interfaces.rest.system.dto;

import java.time.OffsetDateTime;

/** 健康检查响应 DTO。 */
public record HealthResponse(
        String service,
        String status,
        String version,
        OffsetDateTime timestamp,
        /** 当前配置的扫描方式，不代表服务连通或某份文件已通过检测。 */
        String scanner,
        /** 后台任务调度是否开启。 */
        boolean processingEnabled,
        /** OFF 关闭、RULES 本地规则、MODEL 本机模型，仅表示配置方式。 */
        String metadataMode,
        /** 是否配置本机语义索引，不能代表任一版本已经建好索引。 */
        boolean embeddingEnabled) {}
