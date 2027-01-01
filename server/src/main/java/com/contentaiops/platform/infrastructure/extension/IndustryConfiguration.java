package com.contentaiops.platform.infrastructure.extension;

import com.contentaiops.platform.application.port.out.extension.IndustryRules;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.*;

/** 社区装配默认为空，禁止从用户输入或类路径自动发现行业代码。 */
@Configuration
public class IndustryConfiguration {
    /** 行业工程由启动入口显式传入已经校验的注册表。 */
    @Bean
    @ConditionalOnMissingBean(IndustryRules.class)
    public RuleRegistry communityRules() {
        return new RuleRegistry(Map.of());
    }
}
