package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.asset.AssetVersionRepository;
import com.contentaiops.platform.domain.asset.*;
import com.contentaiops.platform.infrastructure.mapper.AssetVersionMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.AssetVersionRow;
import com.contentaiops.platform.infrastructure.persistence.entity.VersionDecisionRow;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class AssetVersionRepositoryImpl implements AssetVersionRepository {
    private final AssetVersionMapper mapper;
    private final ObjectMapper json;

    /** 创建资产版本仓储并注入 Mapper 与 ObjectMapper，禁用日期时间戳序列化。 */
    public AssetVersionRepositoryImpl(AssetVersionMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json.copy().disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    /** 对资产行加锁，资产不存在时抛出未找到异常。 */
    public void lockAsset(UUID workspaceId, UUID assetId) {
        // 行锁未命中说明资产不存在或不属于该工作空间
        if (mapper.lockAsset(workspaceId, assetId) == null) throw new ApplicationExceptions.NotFound("资产不存在");
    }

    /** 计算资产下一个版本号。 */
    public int nextNumber(UUID workspaceId, UUID assetId) {
        return mapper.nextNumber(workspaceId, assetId);
    }

    /** 按工作空间、资产与版本 ID 查询版本。 */
    public Optional<AssetVersion> find(UUID workspaceId, UUID assetId, UUID versionId) {
        return Optional.ofNullable(mapper.find(workspaceId, assetId, versionId)).map(this::domain);
    }

    /** 按工作空间与版本 ID 查询版本，不限定所属资产。 */
    @Override
    public Optional<AssetVersion> findByWorkspaceAndId(UUID workspaceId, UUID versionId) {
        return Optional.ofNullable(mapper.findByWorkspaceAndId(workspaceId, versionId))
                .map(this::domain);
    }

    /** 按工作空间、资产、创建人与幂等请求键查询版本。 */
    public Optional<AssetVersion> findRequest(UUID workspaceId, UUID assetId, UUID actorId, UUID requestKey) {
        return Optional.ofNullable(mapper.findRequest(workspaceId, assetId, actorId, requestKey))
                .map(this::domain);
    }

    /** 按版本号倒序分页查询版本；actorId 非空时仅返回其创建或审核的版本。 */
    public List<AssetVersion> list(UUID workspaceId, UUID assetId, UUID actorId, long offset, int limit) {
        return mapper.list(workspaceId, assetId, actorId, offset, limit).stream()
                .map(this::domain)
                .toList();
    }

    /** 写入版本并建立与内容文件列表的关联。 */
    public AssetVersion create(AssetVersion version) {
        mapper.insert(row(version));
        // 逐个建立版本与内容文件的关联
        for (UUID fileId : version.content().fileIds()) mapper.attach(version.workspaceId(), version.id(), fileId);
        return version;
    }

    /** 乐观锁更新版本审核信息，影响行数不为 1 时抛出并发冲突异常。 */
    public AssetVersion update(AssetVersion version) {
        // 乐观锁版本不匹配说明版本已被并发修改
        if (mapper.update(row(version)) != 1) throw new ApplicationExceptions.Conflict("版本已被其他请求修改，请刷新重试");
        return version;
    }

    /** 追加版本审核决策并序列化检查项。 */
    public void appendDecision(VersionDecision decision) {
        var row = new VersionDecisionRow();
        row.id = decision.id();
        row.workspaceId = decision.workspaceId();
        row.versionId = decision.versionId();
        row.actorId = decision.actorId();
        row.decision = decision.decision();
        row.reason = decision.reason();
        row.createdAt = decision.createdAt();
        // 检查项序列化为 JSON 文本写入
        row.checks = write(decision.checks());
        mapper.appendDecision(row);
    }

    /** 分页查询版本审核决策并反序列化检查项 JSON。 */
    public List<VersionDecision> decisions(UUID workspaceId, UUID versionId, long offset, int limit) {
        return mapper.decisions(workspaceId, versionId, offset, limit).stream()
                .map(row -> {
                    // 反序列化检查项 JSON 为布尔映射
                    try {
                        java.util.Map<String, Boolean> checks = json.readValue(
                                row.checks,
                                new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String, Boolean>>() {});
                        return new VersionDecision(
                                row.id,
                                row.workspaceId,
                                row.versionId,
                                row.actorId,
                                row.decision,
                                row.reason,
                                row.createdAt,
                                checks);
                    } catch (JsonProcessingException exception) {
                        // 解析失败转换为非法状态异常并保留原始异常
                        throw new IllegalStateException("审核记录无法读取", exception);
                    }
                })
                .toList();
    }

    /** 设置资产当前版本指针。 */
    public void setCurrent(UUID workspaceId, UUID assetId, UUID versionId) {
        mapper.setCurrent(workspaceId, assetId, versionId);
    }

    /** 清空匹配的资产当前版本指针。 */
    public void clearCurrent(UUID workspaceId, UUID assetId, UUID versionId) {
        mapper.clearCurrent(workspaceId, assetId, versionId);
    }

    /** 将版本行还原为领域版本对象，并反序列化内容与发布范围 JSON。 */
    private AssetVersion domain(AssetVersionRow row) {
        return new AssetVersion(
                row.id,
                row.workspaceId,
                row.assetId,
                row.versionNumber,
                row.previousVersionId,
                row.requestKey,
                read(row.content, VersionContent.class),
                row.createdBy,
                row.createdAt,
                VersionStatus.valueOf(row.status),
                LicenseStatus.valueOf(row.licenseStatus),
                row.reviewerId,
                row.reviewComment,
                read(row.publication, PublicationScope.class),
                row.lockVersion);
    }

    /** 将领域版本转换为持久化行，并序列化内容与发布范围为 JSON 文本。 */
    private AssetVersionRow row(AssetVersion v) {
        AssetVersionRow row = new AssetVersionRow();
        row.id = v.id();
        row.workspaceId = v.workspaceId();
        row.assetId = v.assetId();
        row.versionNumber = v.number();
        row.previousVersionId = v.previousVersionId();
        row.requestKey = v.requestKey();
        row.content = write(v.content());
        row.createdBy = v.createdBy();
        row.createdAt = v.createdAt();
        row.status = v.status().name();
        row.licenseStatus = v.licenseStatus().name();
        row.reviewerId = v.reviewerId();
        row.reviewComment = v.reviewComment();
        row.publication = write(v.publication());
        row.lockVersion = v.lockVersion();
        return row;
    }

    /** 将对象序列化为 JSON 文本，空值返回 null，失败时抛出非法状态异常。 */
    private String write(Object value) {
        if (value == null) return null;
        // 序列化 JSON 快照，失败转换为非法状态异常
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法保存版本快照", exception);
        }
    }

    /** 将 JSON 文本反序列化为目标类型，空值返回 null，失败时抛出非法状态异常。 */
    private <T> T read(String value, Class<T> type) {
        if (value == null) return null;
        // 反序列化 JSON 快照，失败转换为非法状态异常
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("版本快照无法读取", exception);
        }
    }
}
