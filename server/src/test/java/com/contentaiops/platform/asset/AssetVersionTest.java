package com.contentaiops.platform.asset;

import static org.junit.jupiter.api.Assertions.*;

import com.contentaiops.platform.domain.asset.*;
import java.time.OffsetDateTime;
import java.util.*;
import org.junit.jupiter.api.Test;

class AssetVersionTest {
    static final OffsetDateTime NOW = OffsetDateTime.parse("2026-01-01T00:00:00Z");
    static final UUID WORKSPACE = UUID.randomUUID();
    static final UUID ASSET = UUID.randomUUID();
    static final UUID AUTHOR = UUID.randomUUID();
    static final UUID REVIEWER = UUID.randomUUID();
    static final UUID FILE = UUID.randomUUID();

    static SourceLicense license() {
        return new SourceLicense(
                "SELF_AUTHORED",
                "Synthetic guide",
                "Example team",
                "Created in house",
                NOW.minusDays(1),
                "Internal source",
                "Synthetic license evidence",
                Set.of("INTERNAL", "EXTERNAL"),
                Set.of("advisors"),
                Set.of("LOCAL"),
                Set.of("CN"),
                NOW.minusDays(1),
                NOW.plusDays(30));
    }

    static VersionContent content() {
        return new VersionContent("Guide", "guide", Set.of("topic.a"), List.of(FILE), license(), null);
    }

    static AssetVersion draft() {
        return AssetVersion.create(WORKSPACE, ASSET, 1, null, UUID.randomUUID(), content(), AUTHOR, NOW);
    }

    static Map<String, Boolean> checks(boolean pass) {
        return Map.of("CONTENT_CORRECT", pass, "FORMAT_READABLE", pass, "PURPOSE_MATCH", pass);
    }

    static PublicationScope scope() {
        return new PublicationScope("EXTERNAL", "advisors", "LOCAL", "CN", NOW, NOW.plusDays(10));
    }

    static AssetVersion approved() {
        return draft().submit(REVIEWER).review(REVIEWER, true, "All checks passed", checks(true));
    }

    @Test
    void contentAndLicenseCollectionsAreFrozen() {
        var files = new ArrayList<>(List.of(FILE));
        var tags = new HashSet<>(Set.of("tag"));
        var content = new VersionContent("Guide", "guide", tags, files, license(), null);
        files.clear();
        tags.clear();
        assertEquals(List.of(FILE), content.fileIds());
        assertEquals(Set.of("tag"), content.tags());
        assertThrows(
                UnsupportedOperationException.class, () -> content.fileIds().clear());
        assertThrows(
                UnsupportedOperationException.class,
                () -> content.sourceLicense().purposes().clear());
    }

    @Test
    void equivalentOffsetsHaveTheSameCanonicalLicenseForIdempotentConfirmation() {
        var source = license();
        var offset = java.time.ZoneOffset.ofHours(8);
        var equivalent = new SourceLicense(
                source.sourceType(),
                source.sourceName(),
                source.author(),
                source.acquisitionMethod(),
                source.acquiredAt().withOffsetSameInstant(offset),
                source.reference(),
                source.evidence(),
                source.purposes(),
                source.audiences(),
                source.channels(),
                source.regions(),
                source.validFrom().withOffsetSameInstant(offset),
                source.validUntil().withOffsetSameInstant(offset));
        assertEquals(source, equivalent);
        assertEquals(
                scope(),
                new PublicationScope(
                        "EXTERNAL",
                        "advisors",
                        "LOCAL",
                        "CN",
                        NOW.withOffsetSameInstant(offset),
                        NOW.plusDays(10).withOffsetSameInstant(offset)));
    }

    @Test
    void authorCannotReviewOwnDraftEvenWhenTheyHaveReviewRole() {
        assertThrows(AssetStateException.class, () -> draft().submit(AUTHOR));
        AssetVersion submitted = draft().submit(REVIEWER);
        assertThrows(AssetStateException.class, () -> submitted.review(AUTHOR, true, "Self approved", checks(true)));
        assertThrows(
                AssetStateException.class,
                () -> submitted.review(UUID.randomUUID(), true, "Other reviewer", checks(true)));
    }

    @Test
    void approvalRequiresAllExactMandatoryChecks() {
        var submitted = draft().submit(REVIEWER);
        assertThrows(AssetStateException.class, () -> submitted.review(REVIEWER, true, "Missing checks", Map.of()));
        assertThrows(AssetStateException.class, () -> submitted.review(REVIEWER, true, "Failed checks", checks(false)));
        assertThrows(AssetStateException.class, () -> submitted.review(REVIEWER, false, " ", checks(false)));
        assertEquals(
                VersionStatus.APPROVED,
                submitted.review(REVIEWER, true, "Passed", checks(true)).status());
    }

    @Test
    void rejectionAndResubmissionPreserveBothSnapshotsAndReasons() {
        var returned = draft().submit(REVIEWER).review(REVIEWER, false, "Missing source explanation", checks(false));
        var next = AssetVersion.create(
                WORKSPACE, ASSET, 2, returned.id(), UUID.randomUUID(), content(), AUTHOR, NOW.plusHours(1));
        assertEquals(VersionStatus.CHANGES_REQUESTED, returned.status());
        assertEquals("Missing source explanation", returned.reviewComment());
        assertNotEquals(returned.id(), next.id());
        assertEquals(returned.id(), next.previousVersionId());
        assertThrows(AssetStateException.class, () -> returned.submit(REVIEWER));
    }

    @Test
    void unknownOrUnreviewedMaterialCannotBePublished() {
        assertThrows(AssetStateException.class, () -> approved().publish(scope(), NOW));
        assertThrows(AssetStateException.class, () -> draft().verifyLicense(LicenseStatus.VERIFIED)
                .publish(scope(), NOW));
        assertEquals(
                VersionStatus.PUBLISHED,
                approved()
                        .verifyLicense(LicenseStatus.VERIFIED)
                        .publish(scope(), NOW)
                        .status());
    }

    @Test
    void licenseMustCoverEveryDimensionAndTheEntireWindow() {
        var ready = approved().verifyLicense(LicenseStatus.VERIFIED);
        for (var scope : List.of(
                new PublicationScope("EXTERNAL", "teachers", "LOCAL", "CN", NOW, NOW.plusDays(1)),
                new PublicationScope("EXTERNAL", "advisors", "OTHER", "CN", NOW, NOW.plusDays(1)),
                new PublicationScope("EXTERNAL", "advisors", "LOCAL", "OTHER", NOW, NOW.plusDays(1)),
                new PublicationScope(
                        "EXTERNAL",
                        "advisors",
                        "LOCAL",
                        "CN",
                        NOW,
                        NOW.plusDays(30).plusSeconds(1)))) {
            assertThrows(AssetStateException.class, () -> ready.publish(scope, NOW));
        }
        assertTrue(
                license().covers(new PublicationScope("EXTERNAL", "advisors", "LOCAL", "CN", NOW, NOW.plusDays(30))));
        assertTrue(license().validAt(NOW.minusDays(1)));
        assertFalse(license().validAt(NOW.plusDays(30)));
    }

    @Test
    void verifiedStatusRequiresCompleteEvidenceAndCannotReviveRevokedVersions() {
        var incomplete =
                new SourceLicense("", "", "", "", null, "", "", Set.of(), Set.of(), Set.of(), Set.of(), null, null);
        var draft = AssetVersion.create(
                WORKSPACE,
                ASSET,
                1,
                null,
                UUID.randomUUID(),
                new VersionContent("Draft", "guide", Set.of(), List.of(FILE), incomplete, null),
                AUTHOR,
                NOW);
        assertThrows(AssetStateException.class, () -> draft.verifyLicense(LicenseStatus.VERIFIED));
        var published = approved().verifyLicense(LicenseStatus.VERIFIED).publish(scope(), NOW);
        var revoked = published.verifyLicense(LicenseStatus.REVOKED);
        assertThrows(AssetStateException.class, () -> revoked.verifyLicense(LicenseStatus.VERIFIED));
        assertThrows(AssetStateException.class, () -> published.verifyLicense(LicenseStatus.DENIED));
        assertThrows(AssetStateException.class, () -> published.withdraw().verifyLicense(LicenseStatus.VERIFIED));
    }
}
