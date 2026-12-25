package com.contentaiops.platform.interfaces.rest.system;

import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.system.dto.HealthResponse;
import java.time.OffsetDateTime;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
/** 服务健康检查 HTTP 适配器。 */
public class HealthController {
    private final String version;

    public HealthController(@Value("${info.app.version:0.1.0-SNAPSHOT}") String version) {
        this.version = version;
    }

    @GetMapping("/health")
    public ApiResponse<HealthResponse> health() {
        return ApiResponse.success(new HealthResponse("content-ai-ops-api", "UP", version, OffsetDateTime.now()));
    }
}
