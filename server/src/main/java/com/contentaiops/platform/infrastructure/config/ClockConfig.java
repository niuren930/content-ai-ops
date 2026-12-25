package com.contentaiops.platform.infrastructure.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 提供统一的时间来源，生产环境固定使用 UTC，测试可替换为固定时钟。 */
@Configuration
public class ClockConfig {
    /** 注册全局 UTC 时钟，确保业务时间不依赖服务器本地时区。 */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
