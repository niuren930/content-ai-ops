package com.contentaiops.platform.domain.asset;

import java.time.OffsetDateTime;
import java.util.Set;

/** 随内容版本冻结的来源与权利声明；核验决定另行追加，不覆盖这份声明。 */
public record SourceLicense(
        String sourceType,
        String sourceName,
        String author,
        String acquisitionMethod,
        OffsetDateTime acquiredAt,
        String reference,
        String evidence,
        Set<String> purposes,
        Set<String> audiences,
        Set<String> channels,
        Set<String> regions,
        OffsetDateTime validFrom,
        OffsetDateTime validUntil) {
    /** 规范化来源字段与允许范围集合，将取得时间和有效期统一为 UTC，并校验有效期区间合法。 */
    public SourceLicense {
        sourceType = text(sourceType);
        sourceName = text(sourceName);
        author = text(author);
        acquisitionMethod = text(acquisitionMethod);
        reference = text(reference);
        evidence = text(evidence);
        purposes = values(purposes);
        audiences = values(audiences);
        channels = values(channels);
        regions = values(regions);
        acquiredAt = utc(acquiredAt);
        validFrom = utc(validFrom);
        validUntil = utc(validUntil);
        // 起止时间均存在时，许可结束时间必须晚于开始时间
        if (validFrom != null && validUntil != null && !validFrom.isBefore(validUntil)) {
            throw new IllegalArgumentException("许可结束时间必须晚于开始时间");
        }
    }

    /** 复核许可声明是否已补全来源、作者、取得方式、时间、出处、证据、允许范围和有效期；缺失时不允许核验通过。 */
    public void requireEvidence() {
        // 任一必填来源与许可要素为空，都要求通过补全信息的新版本处理
        if (sourceType.isBlank()
                || sourceName.isBlank()
                || author.isBlank()
                || acquisitionMethod.isBlank()
                || acquiredAt == null
                || reference.isBlank()
                || evidence.isBlank()
                || purposes.isEmpty()
                || audiences.isEmpty()
                || channels.isEmpty()
                || regions.isEmpty()
                || validFrom == null
                || validUntil == null) {
            throw new AssetStateException("核验许可前必须补全来源、作者、取得方式、时间、出处、证据、允许范围和有效期；请创建补全信息的新版本");
        }
    }

    /**
     * 判断发布范围是否被来源许可完整覆盖：用途、受众、渠道和地域须逐一落入许可允许范围，
     * 且发布使用窗口必须完整落在许可有效期内。
     */
    public boolean covers(PublicationScope scope) {
        return coversDimensions(scope) && coversPeriod(scope);
    }

    /** 用途、受众、渠道和地域须全部匹配，便于覆盖计算单独报告范围不符。 */
    public boolean coversDimensions(PublicationScope scope) {
        return purposes.contains(scope.purpose())
                && audiences.contains(scope.audience())
                && channels.contains(scope.channel())
                && regions.contains(scope.region());
    }

    /** 授权期限必须完整包含使用窗口，允许两个区间的起止边界重合。 */
    public boolean coversPeriod(PublicationScope scope) {
        return validFrom != null
                && validUntil != null
                && !scope.from().isBefore(validFrom)
                && !scope.until().isAfter(validUntil);
    }

    /** 判断给定时刻是否处于许可有效期内（左闭右开）。 */
    public boolean validAt(OffsetDateTime instant) {
        // 有效期未补全视为无效；validFrom 含当前时刻，validUntil 不含
        return validFrom != null && validUntil != null && !instant.isBefore(validFrom) && instant.isBefore(validUntil);
    }

    /** 清理来源文本：空值转为空串，去除首尾空白并限制不超过 2000 个字符。 */
    private static String text(String value) {
        if (value != null && value.length() > 2000) throw new IllegalArgumentException("来源字段不能超过 2000 个字符");
        return value == null ? "" : value.trim();
    }

    /** 将可空时间转换为 UTC 偏移，空值保持为空。 */
    private static OffsetDateTime utc(OffsetDateTime value) {
        return value == null ? null : value.withOffsetSameInstant(java.time.ZoneOffset.UTC);
    }

    /** 规范化许可范围集合：空值返回空集合，最多 100 项，每项非空且不超过 160 个字符，去重后不可变。 */
    private static Set<String> values(Set<String> values) {
        if (values == null) return Set.of();
        // 限制范围项数量与单项长度，避免非法范围进入许可冻结声明
        if (values.size() > 100 || values.stream().anyMatch(v -> v == null || v.isBlank() || v.length() > 160)) {
            throw new IllegalArgumentException("许可范围最多 100 项，每项必须是非空且不超过 160 个字符的编码");
        }
        // 去除首尾空白并收集为不可变集合
        return values.stream().map(String::trim).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
}
