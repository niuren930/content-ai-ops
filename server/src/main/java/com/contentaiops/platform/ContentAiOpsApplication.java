package com.contentaiops.platform;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
/** Content AI Ops API 的 Spring Boot 启动入口。 */
public class ContentAiOpsApplication {
    /** 启动 API、数据库迁移和 Web 运行时。 */
    public static void main(String[] args) {
        SpringApplication.run(ContentAiOpsApplication.class, args);
    }
}

