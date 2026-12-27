package com.contentaiops.platform.planning;

import static org.junit.jupiter.api.Assertions.*;

import com.contentaiops.platform.domain.asset.*;
import com.contentaiops.platform.domain.planning.*;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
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
        PlanRequirement requirement = PlanRequirement.create(WORKSPACE, UUID.randomUUID(), key, ACTOR, NOW);
        RequirementRevision revision = RequirementRevision.create(
                WORKSPACE,
                requirement.id(),
                1,
                key + " 标题",
                type,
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
