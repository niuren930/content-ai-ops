package com.contentaiops.platform.domain.planning;

import java.util.*;

/** 纯领域覆盖算法：按用途、许可全期、类型、内容去重、需求上限和渠道回执计算覆盖。 */
public final class CoverageCalculator {
    private CoverageCalculator() {}

    public static CoverageCalculation calculate(
            PreparationPlan plan, List<RequirementSnapshot> snapshots, List<CoverageCandidate> candidates) {
        return calculate(plan, snapshots, candidates, null);
    }

    /** channelReadyVersionIds 为空集时所有合格候选均待上架；为 null 时保留旧调用方的内容就绪语义。 */
    public static CoverageCalculation calculate(
            PreparationPlan plan,
            List<RequirementSnapshot> snapshots,
            List<CoverageCandidate> candidates,
            Set<UUID> channelReadyVersionIds) {
        List<RequirementSnapshot> active = snapshots.stream()
                .filter(snapshot -> snapshot.requirement().status() == RequirementStatus.ACTIVE)
                .sorted(Comparator.comparing(snapshot -> snapshot.requirement().stableKey()))
                .toList();
        if (active.isEmpty()) {
            return new CoverageCalculation(List.of(), CoverageSummary.empty("NO_REQUIRED_ITEMS"));
        }
        List<CoverageCandidate> ordered = candidates.stream()
                .sorted(Comparator.comparing(CoverageCandidate::versionCreatedAt, Comparator.reverseOrder())
                        .thenComparing(candidate -> candidate.assetId().toString()))
                .toList();
        Map<UUID, DraftLine> linesByRequirement = new LinkedHashMap<>();
        for (RequirementSnapshot snapshot : active) {
            linesByRequirement.put(
                    snapshot.requirement().id(), evaluate(plan, snapshot, ordered, channelReadyVersionIds));
        }
        List<CoverageLine> lines =
                linesByRequirement.values().stream().map(DraftLine::toDomain).toList();
        int requiredCount = (int) active.stream()
                .filter(snapshot -> snapshot.revision().required())
                .count();
        int requiredQuantity = lines.stream()
                .filter(CoverageLine::required)
                .mapToInt(CoverageLine::requiredQuantity)
                .sum();
        int eligibleQuantity = lines.stream()
                .filter(CoverageLine::required)
                .mapToInt(CoverageLine::eligibleQuantity)
                .sum();
        int readyQuantity = lines.stream()
                .filter(CoverageLine::required)
                .mapToInt(CoverageLine::readyQuantity)
                .sum();
        int missingQuantity = lines.stream()
                .filter(CoverageLine::required)
                .mapToInt(CoverageLine::missingQuantity)
                .sum();
        int pending = lines.stream()
                .filter(CoverageLine::required)
                .mapToInt(CoverageLine::pendingListingQuantity)
                .sum();
        boolean fullyCovered = requiredCount > 0 && missingQuantity == 0 && pending == 0;
        CoverageSummary summary = new CoverageSummary(
                active.size(),
                requiredCount,
                requiredQuantity,
                eligibleQuantity,
                readyQuantity,
                missingQuantity,
                pending,
                fullyCovered,
                requiredCount == 0 ? "NO_REQUIRED_ITEMS" : null);
        return new CoverageCalculation(lines, summary);
    }

    private static DraftLine evaluate(
            PreparationPlan plan,
            RequirementSnapshot snapshot,
            List<CoverageCandidate> candidates,
            Set<UUID> channelReadyVersionIds) {
        RequirementRevision revision = snapshot.revision();
        EnumMap<CoverageReason, Integer> exclusions = new EnumMap<>(CoverageReason.class);
        Set<String> digests = new HashSet<>();
        List<CoverageCandidate> selected = new ArrayList<>();
        for (CoverageCandidate candidate : candidates) {
            CoverageReason reason = exclusionReason(plan, revision, candidate);
            if (reason == null && !digests.add(candidate.logicalDigest())) {
                reason = CoverageReason.DUPLICATE_CONTENT;
            }
            if (reason == null && selected.size() >= revision.quantity()) {
                reason = CoverageReason.CAPACITY_EXCEEDED;
            }
            if (reason != null) {
                exclusions.merge(reason, 1, Integer::sum);
            } else {
                selected.add(candidate);
            }
        }
        int eligible = selected.size();
        int ready = channelReadyVersionIds == null
                ? eligible
                : (int) selected.stream()
                        .filter(candidate -> channelReadyVersionIds.contains(candidate.versionId()))
                        .count();
        int missing = revision.quantity() - eligible;
        int pending = eligible - ready;
        return new DraftLine(
                snapshot,
                eligible,
                ready,
                missing,
                pending,
                exclusions.entrySet().stream()
                        .sorted(Map.Entry.comparingByKey())
                        .map(entry -> new CoverageExclusion(entry.getKey(), entry.getValue()))
                        .toList(),
                selected);
    }

    private static CoverageReason exclusionReason(
            PreparationPlan plan, RequirementRevision revision, CoverageCandidate candidate) {
        if (!candidate.content().typeCode().equals(revision.typeCode())) return CoverageReason.TYPE_MISMATCH;
        if (candidate.assetStatus() == com.contentaiops.platform.domain.asset.AssetStatus.WITHDRAWN)
            return CoverageReason.ASSET_WITHDRAWN;
        if (!candidate.currentVersion()) return CoverageReason.VERSION_NOT_CURRENT;
        if (candidate.versionStatus() != com.contentaiops.platform.domain.asset.VersionStatus.PUBLISHED)
            return CoverageReason.VERSION_NOT_PUBLISHED;
        if (candidate.licenseStatus() != com.contentaiops.platform.domain.asset.LicenseStatus.VERIFIED)
            return CoverageReason.LICENSE_NOT_VERIFIED;
        var license = candidate.content().sourceLicense();
        if (!license.purposes().contains(plan.purpose())
                || !license.audiences().contains(plan.audience())
                || !license.channels().contains(plan.channel())
                || !license.regions().contains(plan.region())) {
            return CoverageReason.LICENSE_SCOPE_MISMATCH;
        }
        if (license.validFrom() == null
                || license.validUntil() == null
                || plan.useFrom().isBefore(license.validFrom())
                || plan.useUntil().isAfter(license.validUntil())) {
            return CoverageReason.LICENSE_PERIOD_MISMATCH;
        }
        if (!candidate.filesSafe()) return CoverageReason.FILE_NOT_READY;
        return null;
    }

    private record DraftLine(
            RequirementSnapshot snapshot,
            int eligible,
            int ready,
            int missing,
            int pending,
            List<CoverageExclusion> exclusions,
            List<CoverageCandidate> selected) {
        CoverageLine toDomain() {
            return new CoverageLine(
                    UUID.randomUUID(),
                    snapshot.requirement().workspaceId(),
                    null,
                    snapshot.requirement().id(),
                    snapshot.revision().id(),
                    snapshot.requirement().stableKey(),
                    snapshot.revision().title(),
                    snapshot.revision().typeCode(),
                    snapshot.revision().required(),
                    snapshot.revision().deadlineAt(),
                    snapshot.revision().quantity(),
                    eligible,
                    ready,
                    missing,
                    pending,
                    exclusions,
                    selected.stream().map(CoverageCandidate::versionId).toList(),
                    selected.stream().map(CoverageCandidate::assetId).toList());
        }
    }
}
