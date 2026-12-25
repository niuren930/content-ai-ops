package com.contentaiops.platform.interfaces.rest.system.dto;

import java.time.OffsetDateTime;

/** 健康检查响应 DTO。 */
public record HealthResponse(String service, String status, String version, OffsetDateTime timestamp) {
}
