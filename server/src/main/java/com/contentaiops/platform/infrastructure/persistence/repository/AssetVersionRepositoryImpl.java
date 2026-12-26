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

    public AssetVersionRepositoryImpl(AssetVersionMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json.copy().disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    public void lockAsset(UUID workspaceId, UUID assetId) {
        if (mapper.lockAsset(workspaceId, assetId) == null) throw new ApplicationExceptions.NotFound("资产不存在");
    }

    public int nextNumber(UUID workspaceId, UUID assetId) {
        return mapper.nextNumber(workspaceId, assetId);
    }

    public Optional<AssetVersion> find(UUID workspaceId, UUID assetId, UUID versionId) {
        return Optional.ofNullable(mapper.find(workspaceId, assetId, versionId)).map(this::domain);
    }

    @Override
    public Optional<AssetVersion> findByWorkspaceAndId(UUID workspaceId, UUID versionId) {
        return Optional.ofNullable(mapper.findByWorkspaceAndId(workspaceId, versionId))
                .map(this::domain);
    }

    public Optional<AssetVersion> findRequest(UUID workspaceId, UUID assetId, UUID actorId, UUID requestKey) {
        return Optional.ofNullable(mapper.findRequest(workspaceId, assetId, actorId, requestKey))
                .map(this::domain);
    }

    public List<AssetVersion> list(UUID workspaceId, UUID assetId, UUID actorId, long offset, int limit) {
        return mapper.list(workspaceId, assetId, actorId, offset, limit).stream()
                .map(this::domain)
                .toList();
    }

    public AssetVersion create(AssetVersion version) {
        mapper.insert(row(version));
        for (UUID fileId : version.content().fileIds()) mapper.attach(version.workspaceId(), version.id(), fileId);
        return version;
    }

    public AssetVersion update(AssetVersion version) {
        if (mapper.update(row(version)) != 1) throw new ApplicationExceptions.Conflict("版本已被其他请求修改，请刷新重试");
        return version;
    }

    public void appendDecision(VersionDecision decision) {
        var row = new VersionDecisionRow();
        row.id = decision.id();
        row.workspaceId = decision.workspaceId();
        row.versionId = decision.versionId();
        row.actorId = decision.actorId();
        row.decision = decision.decision();
        row.reason = decision.reason();
        row.createdAt = decision.createdAt();
        row.checks = write(decision.checks());
        mapper.appendDecision(row);
    }

    public List<VersionDecision> decisions(UUID workspaceId, UUID versionId, long offset, int limit) {
        return mapper.decisions(workspaceId, versionId, offset, limit).stream()
                .map(row -> {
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
                        throw new IllegalStateException("审核记录无法读取", exception);
                    }
                })
                .toList();
    }

    public void setCurrent(UUID workspaceId, UUID assetId, UUID versionId) {
        mapper.setCurrent(workspaceId, assetId, versionId);
    }

    public void clearCurrent(UUID workspaceId, UUID assetId, UUID versionId) {
        mapper.clearCurrent(workspaceId, assetId, versionId);
    }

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

    private String write(Object value) {
        if (value == null) return null;
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法保存版本快照", exception);
        }
    }

    private <T> T read(String value, Class<T> type) {
        if (value == null) return null;
        try {
            return json.readValue(value, type);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("版本快照无法读取", exception);
        }
    }
}
