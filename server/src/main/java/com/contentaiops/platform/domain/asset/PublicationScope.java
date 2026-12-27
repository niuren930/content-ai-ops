package com.contentaiops.platform.domain.asset;

import java.time.OffsetDateTime;
import java.util.Objects;

/** 一次发布声明的用途、目标和完整使用时间区间，时间右端不包含。 */
public record PublicationScope(
        String purpose, String audience, String channel, String region, OffsetDateTime from, OffsetDateTime until) {
    /** 校验发布用途枚举、目标与范围字段及使用时间区间，并将起止时间统一转换为 UTC。 */
    public PublicationScope {
        purpose = required(purpose);
        // 发布用途仅允许内部、外部或受限三种取值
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
        // 使用窗口为左闭右开区间，结束时间必须晚于开始时间
        if (!from.isBefore(until)) throw new IllegalArgumentException("使用结束时间必须晚于开始时间");
    }

    /** 判断目录入库范围是否覆盖另一发放范围，防止来源许可较宽时扩大已批准用途。 */
    public boolean covers(PublicationScope requested) {
        return requested != null
                && purpose.equals(requested.purpose())
                && audience.equals(requested.audience())
                && channel.equals(requested.channel())
                && region.equals(requested.region())
                && !requested.from().isBefore(from)
                && !requested.until().isAfter(until);
    }

    /** 校验用途、受众、渠道或地域范围文本非空且不超过 160 个字符，并去除首尾空白。 */
    private static String required(String value) {
        if (value == null || value.isBlank() || value.length() > 160) {
            throw new IllegalArgumentException("用途和目标范围不能为空且不能超过 160 个字符");
        }
        return value.trim();
    }
}
