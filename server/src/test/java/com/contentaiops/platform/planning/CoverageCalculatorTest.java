package com.contentaiops.platform.planning;

import static org.junit.jupiter.api.Assertions.*;

import com.contentaiops.platform.domain.asset.*;
import com.contentaiops.platform.domain.planning.*;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CoverageCalculatorTest {
    private static final UUID WORKSPACE = UUID.randomUUID();
    private static final UUID ACTOR = UUID.randomUUID();
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 1, 8, 0, 0, 0, ZoneOffset.UTC);
    private static final OffsetDateTime USE_FROM = NOW.plusDays(10);
    private static final OffsetDateTime USE_UNTIL = NOW.plusDays(20);

    /** 相等边界可覆盖完整时段，范围和时段同时不符时优先报告范围错误。 */
    /** 未经核心资格核验的候选不得进入行业判断，匹配也不能突破去重和数量上限。 */
    @Test
    void respectsIndustryBoundary() {
        var called = new ArrayList<UUID>();
        var valid = candidate("合格", "guide", "one", NOW, true, LicenseStatus.VERIFIED);
        var other = candidate("副本", "guide", "one", NOW.minusSeconds(1), true, LicenseStatus.VERIFIED);
        var denied = withLicense(valid, license("other", USE_FROM, USE_UNTIL));
        var result = CoverageCalculator.calculate(
                plan(),
                List.of(requirement("guide", "guide", 2, true)),
                List.of(denied, valid, other),
                Set.of(),
                (r, c) -> {
                    assertNotSame(denied, c);
                    called.add(c.versionId());
                    return null;
                });
        assertEquals(List.of(valid.versionId(), other.versionId()), called);
        assertEquals(1, result.summary().eligibleQuantity());
        assertTrue(hasReason(line(result, "guide"), CoverageReason.DUPLICATE_CONTENT));
    }

    @Test
    void keepsLicenseBoundaryAndExclusionPriority() {
        var plan = plan();
        assertTrue(license("consultants", USE_FROM, USE_UNTIL).covers(plan.publicationScope()));
        var invalid = license("other", USE_FROM.plusHours(1), USE_UNTIL.minusHours(1));
        var candidate = withLicense(candidate("guide", "guide", "digest", NOW, true, LicenseStatus.VERIFIED), invalid);
        var result =
                CoverageCalculator.calculate(plan, List.of(requirement("guide", "guide", 1, true)), List.of(candidate));
        assertEquals(
                List.of(new CoverageExclusion(CoverageReason.LICENSE_SCOPE_MISMATCH, 1)),
                line(result, "guide").exclusions());
    }

    @Test
    void capsEligibleCountDeduplicatesContentAndExplainsExclusions() {
        PreparationPlan plan = plan();
        RequirementSnapshot guide = requirement("guide", "guide", 2, true);
        RequirementSnapshot optional = requirement("poster", "poster", 1, false);
        String sharedDigest = "same-content";
        List<CoverageCandidate> candidates = List.of(
                candidate("guide-a", "guide", sharedDigest, NOW.plusHours(1), true, LicenseStatus.VERIFIED),
                candidate("guide-b", "guide", "guide-b-digest", NOW.plusHours(2), true, LicenseStatus.VERIFIED),
                candidate("guide-copy", "guide", sharedDigest, NOW.plusHours(3), true, LicenseStatus.VERIFIED),
                candidate("poster-a", "poster", "poster-digest", NOW.plusHours(4), true, LicenseStatus.VERIFIED));

        CoverageCalculation result = CoverageCalculator.calculate(plan, List.of(guide, optional), candidates);

        CoverageLine guideLine = line(result, "guide");
        assertEquals(2, guideLine.eligibleQuantity());
        assertEquals(2, guideLine.readyQuantity());
        assertEquals(0, guideLine.missingQuantity());
        assertTrue(guideLine.exclusions().stream().anyMatch(item -> item.reason() == CoverageReason.DUPLICATE_CONTENT));
        CoverageLine posterLine = line(result, "poster");
        assertEquals(1, posterLine.eligibleQuantity());
        assertEquals(1, result.summary().requiredRequirementCount());
        assertEquals(2, result.summary().requiredQuantity());
        assertEquals(0, result.summary().missingQuantity());
        assertTrue(result.summary().fullyCovered());
    }

    @Test
    void excludesWrongScopeExpiredLicenseAndNonCurrentVersion() {
        PreparationPlan plan = plan();
        RequirementSnapshot guide = requirement("guide", "guide", 1, true);
        SourceLicense wrongAudience = license("someone-else", USE_FROM.minusDays(1), USE_UNTIL.plusDays(1));
        SourceLicense expired = license("consultants", USE_FROM.minusDays(1), USE_UNTIL.minusDays(1));
        CoverageCandidate wrongLicense = candidate(
                "wrong-license", "guide", "wrong-license-digest", NOW.plusHours(1), true, LicenseStatus.VERIFIED);
        wrongLicense = withLicense(wrongLicense, wrongAudience);
        CoverageCandidate expiredCandidate =
                candidate("expired", "guide", "expired-digest", NOW.plusHours(2), true, LicenseStatus.VERIFIED);
        expiredCandidate = withLicense(expiredCandidate, expired);
        CoverageCandidate nonCurrent = candidate(
                "non-current", "guide", "non-current-digest", NOW.plusHours(3), false, LicenseStatus.VERIFIED);

        CoverageCalculation result =
                CoverageCalculator.calculate(plan, List.of(guide), List.of(wrongLicense, expiredCandidate, nonCurrent));

        CoverageLine line = line(result, "guide");
        assertEquals(0, line.eligibleQuantity());
        assertEquals(1, line.missingQuantity());
        assertEquals(
                3, line.exclusions().stream().mapToInt(CoverageExclusion::count).sum());
        assertTrue(hasReason(line, CoverageReason.LICENSE_SCOPE_MISMATCH));
        assertTrue(hasReason(line, CoverageReason.LICENSE_PERIOD_MISMATCH));
        assertTrue(hasReason(line, CoverageReason.VERSION_NOT_CURRENT));
        assertFalse(result.summary().fullyCovered());
    }

    @Test
    void verifiedChannelReceiptMovesEligibleContentFromPendingToReady() {
        PreparationPlan plan = plan();
        RequirementSnapshot guide = requirement("guide", "guide", 2, true);
        CoverageCandidate first =
                candidate("guide-a", "guide", "guide-a", NOW.plusHours(1), true, LicenseStatus.VERIFIED);
        CoverageCandidate second =
                candidate("guide-b", "guide", "guide-b", NOW.plusHours(2), true, LicenseStatus.VERIFIED);

        CoverageCalculation result =
                CoverageCalculator.calculate(plan, List.of(guide), List.of(first, second), Set.of(first.versionId()));

        CoverageLine line = line(result, "guide");
        assertEquals(2, line.eligibleQuantity());
        assertEquals(1, line.readyQuantity());
        assertEquals(1, line.pendingListingQuantity());
        assertFalse(result.summary().fullyCovered());
    }

    /** 新增未上架候选或同摘要副本不得挤掉已就绪资料。 */
    @Test
    void readyCandidatesSurviveCapacityAndDuplicateFiltering() {
        var a = candidate("ready-a", "guide", "a", NOW, true, LicenseStatus.VERIFIED);
        var b = candidate("ready-b", "guide", "b", NOW.plusHours(1), true, LicenseStatus.VERIFIED);
        var newer = candidate("new", "guide", "c", NOW.plusHours(2), true, LicenseStatus.VERIFIED);
        var duplicate = candidate("duplicate", "guide", "a", NOW.plusHours(3), true, LicenseStatus.VERIFIED);
        var result = CoverageCalculator.calculate(
                plan(),
                List.of(requirement("guide", "guide", 2, true)),
                List.of(newer, duplicate, a, b),
                Set.of(a.versionId(), b.versionId()));
        assertEquals(2, result.lines().getFirst().readyQuantity());
        assertEquals(0, result.lines().getFirst().pendingListingQuantity());
        assertEquals(
                Set.of(a.versionId(), b.versionId()),
                Set.copyOf(result.lines().getFirst().selectedVersionIds()));
    }

    /** 两款商品各需一张主图，缺少 SKU、大小写不同及字段不全均不能补齐 B 款。 */
    @Test
    void matchesAllBusinessFieldsWithoutGuessingFromTitleOrStableKey() {
        var first = requirement("SKU-A", "main_image", 1, true, Map.of("SKU", "A", "颜色", "红"), false);
        var second = requirement("SKU-B", "main_image", 1, true, Map.of("SKU", "B"), false);
        var photo = withFields("a", "a", Map.of("SKU", "A", "颜色", "红", "平台", "店铺"));
        var candidates = List.of(
                photo,
                withFields("SKU-B", "b", Map.of()),
                withFields("小写", "c", Map.of("SKU", "b")),
                withFields("缺颜色", "d", Map.of("SKU", "A")));
        var result =
                CoverageCalculator.calculate(plan(), List.of(first, second), candidates, Set.of(photo.versionId()));
        assertEquals(1, result.summary().readyQuantity());
        assertEquals(1, result.summary().missingQuantity());
        assertEquals(List.of(photo.versionId()), line(result, "SKU-A").selectedVersionIds());
        assertEquals(
                List.of(new CoverageExclusion(CoverageReason.FIELD_MISMATCH, 4)),
                line(result, "SKU-B").exclusions());
        assertFalse(result.summary().fullyCovered());
    }

    /** 默认允许跨行共享。独占同时排除同文副本，先满足受约束的必需项。 */
    @Test
    void reservesMatchingAssetsAndDigestsOnlyWhenExclusive() {
        var first = requirement("a", "main_image", 1, true);
        var second = requirement("b", "main_image", 1, true);
        var photo = withFields("a", "a", Map.of("SKU", "A"));
        var duplicate = withFields("copy", "a", Map.of("SKU", "A"));
        var shared = CoverageCalculator.calculate(plan(), List.of(first, second), List.of(photo));
        assertTrue(shared.summary().fullyCovered());
        var specific = requirement("z", "main_image", 1, true, Map.of("SKU", "A"), true);
        var optional = requirement("optional", "main_image", 1, false, Map.of("SKU", "A"), true);
        var allocated =
                CoverageCalculator.calculate(plan(), List.of(optional, first, specific), List.of(photo, duplicate));
        assertEquals(1, line(allocated, "z").eligibleQuantity());
        assertEquals(1, allocated.summary().missingQuantity());
        assertTrue(hasReason(line(allocated, "a"), CoverageReason.ALREADY_ALLOCATED));
        assertEquals(0, line(allocated, "optional").eligibleQuantity());
        var other = withFields("other", "different", Map.of("SKU", "B"));
        var complete = CoverageCalculator.calculate(plan(), List.of(first, specific), List.of(other, duplicate, photo));
        assertEquals(List.of(other.versionId()), line(complete, "a").selectedVersionIds());
        assertTrue(complete.summary().fullyCovered());
    }

    /** 若新需求增加必检项，未核对过该项的旧内容不能自动计入或开放。 */
    @Test
    void blocksEarlierReviewWithoutRequiredCheck() {
        var rule = new ContentTypeRule(
                "main_image", "主图", 2, true, List.of(), List.of(new ContentTypeRule.Check("PRICE", "核对价格")));
        var item = requirement("photo", "main_image", 1, true);
        var stricter =
                new RequirementSnapshot(item.requirement(), item.revision().governedBy(rule));
        var old = withFields("旧图", "old", Map.of());
        var result = CoverageCalculator.calculate(plan(), List.of(stricter), List.of(old), Set.of(old.versionId()));
        assertEquals(1, result.summary().missingQuantity());
        assertTrue(hasReason(line(result, "photo"), CoverageReason.REVIEW_RULE_MISMATCH));
        assertFalse(result.summary().fullyCovered());
    }

    /** 保留原有许可与文件约束，仅替换版本业务字段。 */
    private static CoverageCandidate withFields(String title, String digest, Map<String, String> fields) {
        var original = candidate(title, "main_image", digest, NOW, true, LicenseStatus.VERIFIED);
        var old = original.content();
        var content = new VersionContent(
                old.title(),
                old.typeCode(),
                old.tags(),
                old.fileIds(),
                old.sourceLicense(),
                old.acceptanceItems(),
                fields);
        return new CoverageCandidate(
                original.assetId(),
                original.assetTitle(),
                original.assetStatus(),
                original.versionId(),
                true,
                original.versionStatus(),
                original.licenseStatus(),
                content,
                digest,
                true,
                NOW);
    }

    private static boolean hasReason(CoverageLine line, CoverageReason reason) {
        return line.exclusions().stream().anyMatch(item -> item.reason() == reason);
    }

    private static CoverageLine line(CoverageCalculation calculation, String stableKey) {
        return calculation.lines().stream()
                .filter(line -> line.stableKey().equals(stableKey))
                .findFirst()
                .orElseThrow();
    }

    private static PreparationPlan plan() {
        return PreparationPlan.create(
                WORKSPACE,
                "期中复习资料准备",
                "EXTERNAL",
                "consultants",
                "LOCAL",
                "CN",
                "Asia/Shanghai",
                USE_FROM,
                USE_UNTIL,
                USE_FROM.minusDays(7),
                ACTOR,
                UUID.randomUUID(),
                ACTOR,
                NOW);
    }

    private static RequirementSnapshot requirement(String key, String type, int quantity, boolean required) {
        return requirement(key, type, quantity, required, Map.of(), false);
    }

    /** 构造携带匹配条件和跨需求复用策略的首版需求。 */
    private static RequirementSnapshot requirement(
            String key, String type, int quantity, boolean required, Map<String, String> fields, boolean exclusive) {
        PlanRequirement requirement = PlanRequirement.create(WORKSPACE, UUID.randomUUID(), key, ACTOR, NOW);
        RequirementRevision revision = RequirementRevision.create(
                WORKSPACE,
                requirement.id(),
                1,
                key + " 标题",
                type,
                fields,
                exclusive,
                quantity,
                required,
                USE_FROM.minusDays(1),
                List.of("CONTENT_CORRECT", "FORMAT_READABLE"),
                "首次创建",
                ACTOR,
                NOW);
        return new RequirementSnapshot(requirement, revision);
    }

    private static CoverageCandidate candidate(
            String assetName,
            String type,
            String digest,
            OffsetDateTime created,
            boolean current,
            LicenseStatus licenseStatus) {
        VersionContent content = new VersionContent(
                assetName,
                type,
                Set.of(),
                List.of(UUID.randomUUID()),
                license("consultants", USE_FROM.minusDays(1), USE_UNTIL.plusDays(1)),
                List.of("CONTENT_CORRECT", "FORMAT_READABLE"));
        return new CoverageCandidate(
                UUID.nameUUIDFromBytes(assetName.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                assetName,
                AssetStatus.DRAFT,
                UUID.randomUUID(),
                current,
                VersionStatus.PUBLISHED,
                licenseStatus,
                content,
                digest,
                true,
                created);
    }

    private static CoverageCandidate withLicense(CoverageCandidate candidate, SourceLicense license) {
        VersionContent content = new VersionContent(
                candidate.content().title(),
                candidate.content().typeCode(),
                candidate.content().tags(),
                candidate.content().fileIds(),
                license,
                candidate.content().acceptanceItems());
        return new CoverageCandidate(
                candidate.assetId(),
                candidate.assetTitle(),
                candidate.assetStatus(),
                candidate.versionId(),
                candidate.currentVersion(),
                candidate.versionStatus(),
                candidate.licenseStatus(),
                content,
                candidate.logicalDigest(),
                candidate.filesSafe(),
                candidate.versionCreatedAt());
    }

    private static SourceLicense license(String audience, OffsetDateTime from, OffsetDateTime until) {
        return new SourceLicense(
                "self",
                "教研组",
                "运营团队",
                "自制",
                NOW,
                "REF-1",
                "授权书",
                Set.of("EXTERNAL"),
                Set.of(audience),
                Set.of("LOCAL"),
                Set.of("CN"),
                from,
                until);
    }
}
