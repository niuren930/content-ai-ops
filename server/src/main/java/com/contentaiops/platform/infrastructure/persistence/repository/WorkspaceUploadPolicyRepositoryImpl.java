package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.port.out.file.WorkspaceUploadPolicyRepository;
import com.contentaiops.platform.domain.file.WorkspaceUploadPolicy;
import com.contentaiops.platform.infrastructure.mapper.WorkspaceUploadPolicyMapper;
import java.util.*;
import org.springframework.stereotype.Repository;

/** 空间上传策略适配器，配置只在所属空间内生效。 */
@Repository
public class WorkspaceUploadPolicyRepositoryImpl implements WorkspaceUploadPolicyRepository {
    private final WorkspaceUploadPolicyMapper mapper;
    /** 注入配置查询。 */
    public WorkspaceUploadPolicyRepositoryImpl(WorkspaceUploadPolicyMapper mapper) {
        this.mapper = mapper;
    }
    /** 将受控扩展名列表还原为不可变集合。 */
    public Optional<WorkspaceUploadPolicy> find(UUID workspaceId) {
        return Optional.ofNullable(mapper.find(workspaceId))
                .map(row -> new WorkspaceUploadPolicy(
                        Set.of(row.extensions.split(",")),
                        row.maxFileSizeBytes,
                        row.workspaceQuotaBytes,
                        row.lockVersion));
    }
    /** 保存明确配置的限制。 */
    public void save(UUID workspaceId, UUID actorId, WorkspaceUploadPolicy policy) {
        mapper.save(
                workspaceId,
                actorId,
                String.join(",", new TreeSet<>(policy.allowedExtensions())),
                policy.maxFileSizeBytes(),
                policy.workspaceQuotaBytes(),
                policy.lockVersion());
    }
}
