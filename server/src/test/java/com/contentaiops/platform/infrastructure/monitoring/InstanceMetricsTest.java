package com.contentaiops.platform.infrastructure.monitoring;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 不依赖测试机的卷大小或剩余字节数。 */
class InstanceMetricsTest {
    /** 覆盖耗尽、临界值和超出整数容量的真实卷大小。 */
    @Test
    void warnsOnlyBelowTenPercent() {
        long total = 10_000_000_000L;
        assertThat(InstanceMetrics.volumeState(total, 0)).isEqualTo("LOW");
        assertThat(InstanceMetrics.volumeState(total, 999_999_999L)).isEqualTo("LOW");
        assertThat(InstanceMetrics.volumeState(total, 1_000_000_000L)).isEqualTo("OK");
        assertThat(InstanceMetrics.volumeState(total, total)).isEqualTo("OK");
    }
}
