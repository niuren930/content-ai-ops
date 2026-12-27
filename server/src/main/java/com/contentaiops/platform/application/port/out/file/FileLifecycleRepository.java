package com.contentaiops.platform.application.port.out.file;

import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.file.FileRetentionPolicy;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 文件生命周期持久化端口，所有对象访问限定工作空间。 */
public interface FileLifecycleRepository {
    /** 按当前读取范围分页返回文件身份，广泛读取仍检查暂存文件的当前归属。 */
    List<UUID> list(UUID workspaceId, FileReadScope scope, String status, long offset, int limit);
    /** 判断当前身份是否拥有可查看的上传或合法资产关联，检查暂存隔离。 */
    boolean visibleTo(UUID workspaceId, UUID fileId, FileReadScope scope);
    /** 判断全部上传及资产当前归属是否均属于操作者，防止旧上传人改动他人文件。 */
    boolean exclusivelyOwnedBy(UUID workspaceId, UUID fileId, UUID actorId);
    /** 锁定文件行，生命周期写入先取得空间资格锁。 */
    void lock(UUID workspaceId, UUID fileId);
    /** 返回保护性引用类型；归档仅阻止冻结业务引用，物理清理检查所有历史引用。 */
    List<String> references(UUID workspaceId, UUID fileId, boolean physical);
    /** 最近一次归档时间，未归档为空。 */
    OffsetDateTime archivedAt(UUID workspaceId, UUID fileId);
    /** 保存生命周期和中文原因，使用文件的统一并发版本。 */
    void update(ContentFile file, String reason);
    /** 查询空间已保存的保留策略。 */
    Optional<FileRetentionPolicy> policy(UUID workspaceId);
    /** 调用方已锁空间并检查版本，保存完整策略和操作者。 */
    void savePolicy(UUID workspaceId, UUID actorId, FileRetentionPolicy policy);
}
