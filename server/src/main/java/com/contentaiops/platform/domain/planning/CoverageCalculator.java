package com.contentaiops.platform.domain.planning;

import com.contentaiops.platform.domain.asset.PublicationScope;
import java.util.*;

/** 纯领域覆盖算法：按用途、许可全期、类型、内容去重、需求上限和渠道回执计算覆盖。 */
public final class CoverageCalculator {
    /** 就绪优先与独立资产去重的稳定规则版本，历史批次保留旧值。 */
    public static final String RULES_VERSION = "CORE-COVERAGE-3";
    /** 工具类不允许实例化。 */
    private CoverageCalculator() {}

    /** 计算覆盖结果：默认按旧调用方语义将全部合格候选视为内容就绪（渠道回执未接入）。 */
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
        // 仅对生效需求计算覆盖，并按稳定键排序保证输出顺序稳定
        List<RequirementSnapshot> active = snapshots.stream()
                .filter(snapshot -> snapshot.requirement().status() == RequirementStatus.ACTIVE)
                .sorted(Comparator.comparing(snapshot -> snapshot.requirement().stableKey()))
                .toList();
        // 无生效需求时返回空结果，并标记原因码 NO_REQUIRED_ITEMS
        if (active.isEmpty()) {
            return new CoverageCalculation(List.of(), CoverageSummary.empty("NO_REQUIRED_ITEMS"));
        }
        // 先选渠道已就绪候选，再按时间与稳定 ID 排序；去重和封顶不得挤掉可用资料
        List<CoverageCandidate> ordered = candidates.stream()
                .sorted(Comparator.<CoverageCandidate, Boolean>comparing(
                                candidate -> channelReadyVersionIds == null
                                        || channelReadyVersionIds.contains(candidate.versionId()),
                                Comparator.reverseOrder())
                        .thenComparing(CoverageCandidate::versionCreatedAt, Comparator.reverseOrder())
                        .thenComparing(candidate -> candidate.assetId().toString()))
                .toList();
        Map<UUID, DraftLine> linesByRequirement = new LinkedHashMap<>();
        for (RequirementSnapshot snapshot : active) {
            linesByRequirement.put(
                    snapshot.requirement().id(), evaluate(plan, snapshot, ordered, channelReadyVersionIds));
        }
        List<CoverageLine> lines =
                linesByRequirement.values().stream().map(DraftLine::toDomain).toList();
        // 汇总仅统计必选需求的各项数量，非必选需求仅展示单行结果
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
        // 存在必选需求且既无缺口也无待上架数量时，才判定为完全覆盖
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

    /** 针对单个需求评估候选：依次按排除原因、内容摘要去重、需求数量上限筛选，统计合格/就绪/缺口/待上架数量及排除分布。 */
    private static DraftLine evaluate(
            PreparationPlan plan,
            RequirementSnapshot snapshot,
            List<CoverageCandidate> candidates,
            Set<UUID> channelReadyVersionIds) {
        RequirementRevision revision = snapshot.revision();
        EnumMap<CoverageReason, Integer> exclusions = new EnumMap<>(CoverageReason.class);
        Set<String> digests = new HashSet<>();
        Set<UUID> assets = new HashSet<>();
        List<CoverageCandidate> selected = new ArrayList<>();
        var scope = plan.publicationScope();
        for (CoverageCandidate candidate : candidates) {
            CoverageReason reason = exclusionReason(scope, revision, candidate);
            // 先判断硬性排除条件，再按逻辑摘要去重，保证同一内容只入选一次
            if (reason == null && (!digests.add(candidate.logicalDigest()) || !assets.add(candidate.assetId()))) {
                reason = CoverageReason.DUPLICATE_CONTENT;
            }
            // 合格候选达到需求数量上限后其余均计为容量超出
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
        // channelReadyVersionIds 为 null 时沿用内容就绪语义：全部合格候选均视为就绪；否则仅回执版本就绪
        int ready = channelReadyVersionIds == null
                ? eligible
                : (int) selected.stream()
                        .filter(candidate -> channelReadyVersionIds.contains(candidate.versionId()))
                        .count();
        // 缺口为需求数量减合格数量，待上架为合格但尚无渠道回执的数量
        int missing = revision.quantity() - eligible;
        int pending = eligible - ready;
        return new DraftLine(
                snapshot,
                eligible,
                ready,
                missing,
                pending,
                // 排除项按原因枚举顺序排序，输出稳定
                exclusions.entrySet().stream()
                        .sorted(Map.Entry.comparingByKey())
                        .map(entry -> new CoverageExclusion(entry.getKey(), entry.getValue()))
                        .toList(),
                selected);
    }

    /** 判定候选的排除原因：类型、资产撤回、版本当前性与发布状态、许可核验、许可范围与全期覆盖、文件安全就绪；全部通过返回 null。 */
    private static CoverageReason exclusionReason(
            PublicationScope scope, RequirementRevision revision, CoverageCandidate candidate) {
        if (!candidate.content().typeCode().equals(revision.typeCode())) return CoverageReason.TYPE_MISMATCH;
        if (candidate.assetStatus() == com.contentaiops.platform.domain.asset.AssetStatus.WITHDRAWN)
            return CoverageReason.ASSET_WITHDRAWN;
        if (!candidate.currentVersion()) return CoverageReason.VERSION_NOT_CURRENT;
        if (candidate.versionStatus() != com.contentaiops.platform.domain.asset.VersionStatus.PUBLISHED)
            return CoverageReason.VERSION_NOT_PUBLISHED;
        if (candidate.licenseStatus() != com.contentaiops.platform.domain.asset.LicenseStatus.VERIFIED)
            return CoverageReason.LICENSE_NOT_VERIFIED;
        // 先报范围不匹配，再报期限不足，保持历史覆盖批次的原因分类。
        var license = candidate.content().sourceLicense();
        if (!license.coversDimensions(scope)) return CoverageReason.LICENSE_SCOPE_MISMATCH;
        if (!license.coversPeriod(scope)) return CoverageReason.LICENSE_PERIOD_MISMATCH;
        if (!candidate.filesSafe()) return CoverageReason.FILE_NOT_READY;
        return null;
    }

    /** 单需求评估中间结果，记录统计数量、排除分布和入选候选。 */
    private record DraftLine(
            RequirementSnapshot snapshot,
            int eligible,
            int ready,
            int missing,
            int pending,
            List<CoverageExclusion> exclusions,
            List<CoverageCandidate> selected) {
        /** 转换为持久化前的结果行：生成行标识并复制需求修订、统计数量和入选版本/资产标识。 */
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
