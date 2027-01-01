package com.contentaiops.platform.application.distribution;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.contentaiops.platform.application.port.out.asset.*;
import com.contentaiops.platform.application.port.out.file.ContentFileRepository;
import com.contentaiops.platform.domain.asset.*;
import com.contentaiops.platform.domain.distribution.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;

/** 许可当前有效性与入库批准范围的回归。 */
class ReleaseEligibilityTest {
    /** 许可截止的精确时刻不再允许下载，但准备阶段仍可检查冻结范围。 */
    @Test
    void expiredLicenseCannotBeUsedThroughAnOldClaim() {
        var now = OffsetDateTime.parse("2026-12-01T00:00:00Z");
        var workspace = UUID.randomUUID();
        var assetId = UUID.randomUUID();
        var versionId = UUID.randomUUID();
        var assets = mock(AssetRepository.class);
        var versions = mock(AssetVersionRepository.class);
        var files = mock(ContentFileRepository.class);
        var scope = new PublicationScope("EXTERNAL", "group", "LOCAL", "CN", now.minusDays(2), now);
        var license = new SourceLicense(
                "SELF",
                "合成来源",
                "团队",
                "自制",
                now.minusDays(3),
                "出处",
                "证据",
                Set.of("EXTERNAL"),
                Set.of("group"),
                Set.of("LOCAL"),
                Set.of("CN"),
                now.minusDays(2),
                now);
        var version = mock(AssetVersion.class);
        when(assets.findById(workspace, assetId)).thenReturn(Optional.of(Asset.create(workspace, "资产", now)));
        when(versions.find(workspace, assetId, versionId)).thenReturn(Optional.of(version));
        when(version.status()).thenReturn(VersionStatus.PUBLISHED);
        when(version.publication()).thenReturn(scope);
        when(version.hasVerifiedLicenseFor(scope)).thenReturn(true);
        when(version.content())
                .thenReturn(new VersionContent("指南", "guide", Set.of(), List.of(UUID.randomUUID()), license, null));
        var file = mock(com.contentaiops.platform.domain.file.ContentFile.class);
        when(files.findById(eq(workspace), any())).thenReturn(Optional.of(file));
        when(file.isReadyForPublication()).thenReturn(true);
        var revision = new ReleaseRevision(
                UUID.randomUUID(),
                workspace,
                UUID.randomUUID(),
                1,
                "清单",
                "EXTERNAL",
                "group",
                "LOCAL",
                "CN",
                "UTC",
                scope.from(),
                scope.until(),
                scope.from(),
                scope.until(),
                "",
                UUID.randomUUID(),
                now.minusDays(3));
        var item = new ReleaseItem(UUID.randomUUID(), workspace, revision.id(), assetId, versionId, "指南", "guide", now);
        var policy = new ReleaseEligibility(
                assets,
                versions,
                files,
                new com.contentaiops.platform.application.extension.CoverageExtensions(
                        org.mockito.Mockito.mock(
                                com.contentaiops.platform.application.port.out.extension.IndustryRules.class),
                        org.mockito.Mockito.mock(
                                com.contentaiops.platform.application.port.out.extension.ExtensionRepository.class)));
        assertNull(policy.accessProblem(workspace, item, revision, now.minusNanos(1)));
        assertEquals("许可尚未生效或已经过期", policy.accessProblem(workspace, item, revision, now));
        assertNull(policy.problem(workspace, item, revision));
    }
}
