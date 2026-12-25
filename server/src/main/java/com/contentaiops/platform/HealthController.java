package com.contentaiops.platform;

import java.time.OffsetDateTime;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class HealthController {
    private final String version;

    public HealthController(@Value("${info.app.version:0.1.0-SNAPSHOT}") String version) {
        this.version = version;
    }

    @GetMapping("/health")
    public HealthResponse health() {
        return new HealthResponse("content-ai-ops-api", "UP", version, OffsetDateTime.now());
    }

    public record HealthResponse(String service, String status, String version, OffsetDateTime timestamp) {
    }
}

