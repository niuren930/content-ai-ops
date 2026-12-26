package com.contentaiops.platform.domain.asset;

import java.time.OffsetDateTime;
import java.util.Objects;

/** 一次发布声明的用途、目标和完整使用时间区间，时间右端不包含。 */
public record PublicationScope(
        String purpose, String audience, String channel, String region, OffsetDateTime from, OffsetDateTime until) {
    public PublicationScope {
        purpose = required(purpose);
        if (!java.util.Set.of("INTERNAL", "EXTERNAL", "RESTRICTED").contains(purpose)) {
            throw new IllegalArgumentException("发布用途必须是 INTERNAL、EXTERNAL 或 RESTRICTED");
        }
        audience = required(audience);
        channel = required(channel);
        region = required(region);
        Objects.requireNonNull(from, "使用开始时间不能为空");
        Objects.requireNonNull(until, "使用结束时间不能为空");
        from = from.withOffsetSameInstant(java.time.ZoneOffset.UTC);
        until = until.withOffsetSameInstant(java.time.ZoneOffset.UTC);
        if (!from.isBefore(until)) throw new IllegalArgumentException("使用结束时间必须晚于开始时间");
    }

    private static String required(String value) {
        if (value == null || value.isBlank() || value.length() > 160) {
            throw new IllegalArgumentException("用途和目标范围不能为空且不能超过 160 个字符");
        }
        return value.trim();
    }
}
