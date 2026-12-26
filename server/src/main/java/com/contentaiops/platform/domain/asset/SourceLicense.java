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
        if (validFrom != null && validUntil != null && !validFrom.isBefore(validUntil)) {
            throw new IllegalArgumentException("许可结束时间必须晚于开始时间");
        }
    }

    public void requireEvidence() {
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

    public boolean covers(PublicationScope scope) {
        return purposes.contains(scope.purpose())
                && audiences.contains(scope.audience())
                && channels.contains(scope.channel())
                && regions.contains(scope.region())
                && validFrom != null
                && validUntil != null
                && !scope.from().isBefore(validFrom)
                && !scope.until().isAfter(validUntil);
    }

    public boolean validAt(OffsetDateTime instant) {
        return validFrom != null && validUntil != null && !instant.isBefore(validFrom) && instant.isBefore(validUntil);
    }

    private static String text(String value) {
        if (value != null && value.length() > 2000) throw new IllegalArgumentException("来源字段不能超过 2000 个字符");
        return value == null ? "" : value.trim();
    }

    private static OffsetDateTime utc(OffsetDateTime value) {
        return value == null ? null : value.withOffsetSameInstant(java.time.ZoneOffset.UTC);
    }

    private static Set<String> values(Set<String> values) {
        if (values == null) return Set.of();
        if (values.size() > 100 || values.stream().anyMatch(v -> v == null || v.isBlank() || v.length() > 160)) {
            throw new IllegalArgumentException("许可范围最多 100 项，每项必须是非空且不超过 160 个字符的编码");
        }
        return values.stream().map(String::trim).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
}
