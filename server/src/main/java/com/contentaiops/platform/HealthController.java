package com.contentaiops.platform;

import java.time.OffsetDateTime;
import com.contentaiops.platform.common.api.ApiResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
/** 提供不需要登录的服务健康检查接口。 */
public class HealthController {
    private final String version;

    /** 创建健康检查控制器并绑定当前应用版本。 */
    public HealthController(@Value("${info.app.version:0.1.0-SNAPSHOT}") String version) {
        this.version = version;
    }

    /** 返回 API 服务名称、状态和版本，用于容器探针和发布检查。 */
    @GetMapping("/health")
    public ApiResponse<HealthResponse> health() {
        return ApiResponse.success(new HealthResponse("content-ai-ops-api", "UP", version, OffsetDateTime.now()));
    }

    /** 健康检查响应，时间使用带时区的 ISO-8601 格式。 */
    public record HealthResponse(String service, String status, String version, OffsetDateTime timestamp) {
    }
}

