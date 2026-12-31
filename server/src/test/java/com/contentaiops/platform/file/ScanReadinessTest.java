package com.contentaiops.platform.file;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.contentaiops.platform.application.processing.ProcessingPolicy;
import com.contentaiops.platform.infrastructure.config.MalwareScannerConfiguration;
import com.contentaiops.platform.infrastructure.mapper.ContentFileMapper;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

/** 验证生产模式不能悄悄退回开发签名检查。 */
class ScanReadinessTest {
    /** 多配置合并时任意生产环境都必须使用真实引擎并启用处理。 */
    @Test
    void enforcesProductionAndRescansOnlyWithRealEngine() {
        var config = new MalwareScannerConfiguration();
        var files = mock(ContentFileMapper.class);
        var env = new MockEnvironment();
        var policy = new ProcessingPolicy(5, 3, Duration.ofMinutes(5));
        config.scanReadiness(env, files, policy, "signature", true).afterSingletonsInstantiated();
        for (String profile : java.util.List.of("prod", "production")) {
            env.setActiveProfiles("local", profile);
            assertThatThrownBy(config.scanReadiness(env, files, policy, "signature", true)::afterSingletonsInstantiated)
                    .isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(config.scanReadiness(env, files, policy, "clamav", false)::afterSingletonsInstantiated)
                    .isInstanceOf(IllegalStateException.class);
        }
        verifyNoInteractions(files);
        config.scanReadiness(env, files, policy, "clamav", true).afterSingletonsInstantiated();
        verify(files).queueUnverifiedFiles(3);
    }
}
