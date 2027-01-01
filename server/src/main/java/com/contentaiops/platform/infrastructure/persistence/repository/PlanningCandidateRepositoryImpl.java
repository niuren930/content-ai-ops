package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.port.out.planning.PlanningCandidateRepository;
import com.contentaiops.platform.domain.asset.AssetStatus;
import com.contentaiops.platform.domain.asset.LicenseStatus;
import com.contentaiops.platform.domain.asset.VersionContent;
import com.contentaiops.platform.domain.asset.VersionStatus;
import com.contentaiops.platform.domain.planning.CoverageCandidate;
import com.contentaiops.platform.infrastructure.mapper.PlanningCandidateMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class PlanningCandidateRepositoryImpl implements PlanningCandidateRepository {
    private final PlanningCandidateMapper mapper;
    private final ObjectMapper json;

    /** 创建覆盖候选查询仓储并注入 Mapper 与 JSON 序列化器。 */
    public PlanningCandidateRepositoryImpl(PlanningCandidateMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    /** 查询覆盖候选资产版本，过滤缺少版本或内容的记录，并反序列化版本内容供覆盖计算使用。 */
    @Override
    public List<CoverageCandidate> list(UUID workspaceId) {
        return convert(mapper.list(workspaceId));
    }

    /** 查询清单锁定的具体版本，空集合不访问数据库。 */
    @Override
    public List<CoverageCandidate> forVersions(UUID workspaceId, java.util.Set<UUID> versionIds) {
        return versionIds.isEmpty() ? List.of() : convert(mapper.forVersions(workspaceId, versionIds));
    }

    /** 持久化投影统一转为纯领域候选。 */
    private List<CoverageCandidate> convert(
            List<com.contentaiops.platform.infrastructure.persistence.entity.PlanningCandidateRow> rows) {
        return rows.stream()
                .filter(row -> row.versionId != null && row.content != null)
                .map(row -> new CoverageCandidate(
                        row.assetId,
                        row.assetTitle,
                        AssetStatus.valueOf(row.assetStatus),
                        row.versionId,
                        row.currentVersion,
                        VersionStatus.valueOf(row.versionStatus),
                        LicenseStatus.valueOf(row.licenseStatus),
                        read(row.content, VersionContent.class),
                        row.logicalDigest == null ? "" : row.logicalDigest,
                        row.filesSafe,
                        row.versionCreatedAt,
                        row.publication == null
                                ? null
                                : read(row.publication, com.contentaiops.platform.domain.asset.PublicationScope.class)))
                .toList();
    }

    /** 反序列化版本内容 JSON，解析失败时抛出非法状态异常。 */
    private <T> T read(String value, Class<T> type) {
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException exception) {
            // JSON 解析失败时转换为非法状态异常并保留原始异常
            throw new IllegalStateException("覆盖候选版本内容无法读取", exception);
        }
    }
}
