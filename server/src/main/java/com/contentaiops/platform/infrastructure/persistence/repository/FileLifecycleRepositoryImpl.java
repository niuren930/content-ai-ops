package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.file.FileLifecycleRepository;
import com.contentaiops.platform.application.port.out.file.FileReadScope;
import com.contentaiops.platform.domain.file.*;
import com.contentaiops.platform.infrastructure.mapper.FileLifecycleMapper;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.stereotype.Repository;

/** 生命周期与保留策略的 MyBatis 适配器。 */
@Repository
public class FileLifecycleRepositoryImpl implements FileLifecycleRepository {
    private final FileLifecycleMapper mapper;
    /** 注入空间隔离的文件生命周期映射器。 */
    public FileLifecycleRepositoryImpl(FileLifecycleMapper mapper) {
        this.mapper = mapper;
    }
    /** 分页查询可见文件标识。 */
    public List<UUID> list(UUID ws, FileReadScope scope, String status, long offset, int limit) {
        return mapper.list(ws, scope, status, offset, limit);
    }
    /** 检查受限读取范围。 */
    public boolean visibleTo(UUID ws, UUID file, FileReadScope scope) {
        return mapper.visibleTo(ws, file, scope);
    }
    /** 所有复用关系必须属于当前写入人。 */
    public boolean exclusivelyOwnedBy(UUID ws, UUID file, UUID actor) {
        return mapper.exclusivelyOwnedBy(ws, file, actor);
    }
    /** 锁定同空间文件。 */
    public void lock(UUID ws, UUID file) {
        if (mapper.lock(ws, file) == null) throw new ApplicationExceptions.NotFound("文件不存在");
    }
    /** 查询不会被归档或物理清理绕过的引用。 */
    public List<String> references(UUID ws, UUID file, boolean physical) {
        return mapper.references(ws, file, physical);
    }
    /** 读取最近归档时间。 */
    public OffsetDateTime archivedAt(UUID ws, UUID file) {
        return mapper.archivedAt(ws, file);
    }
    /** 乐观锁保存生命周期，零行更新按冲突处理。 */
    public void update(ContentFile file, String reason) {
        if (mapper.update(
                        file.workspaceId(),
                        file.id(),
                        file.lifecycleStatus().name(),
                        reason,
                        file.updatedAt(),
                        file.lockVersion())
                != 1) throw new ApplicationExceptions.Conflict("文件状态已变化，请刷新后重试");
    }
    /** 将策略数据库投影还原为领域值。 */
    public Optional<FileRetentionPolicy> policy(UUID ws) {
        return Optional.ofNullable(mapper.policy(ws))
                .map(p -> new FileRetentionPolicy(
                        p.minimumRetentionDays(), p.physicalDeletionEnabled(), p.lockVersion()));
    }
    /** 保存已经完成版本校验的完整策略。 */
    public void savePolicy(UUID ws, UUID actor, FileRetentionPolicy policy) {
        mapper.savePolicy(
                ws, actor, policy.minimumRetentionDays(), policy.physicalDeletionEnabled(), policy.lockVersion());
    }
}
