package com.contentaiops.platform.application.port.out.file;

import com.contentaiops.platform.domain.file.ContentFile;
import java.util.Optional;
import java.util.UUID;

/**
 * 文件对象持久化端口。
 *
 * <p>所有查询都必须同时携带 workspaceId，持久化写入需按工作空间与摘要去重。
 */
public interface ContentFileRepository {
    /** 按工作空间与文件 ID 查找文件对象。 */
    Optional<ContentFile> findById(UUID workspaceId, UUID fileId);

    /** 按工作空间与内容摘要查找首个存储修订。 */
    Optional<ContentFile> findBySha256(UUID workspaceId, String sha256);

    /** 幂等写入文件对象；并发摘要冲突时返回已经存在的记录。 */
    ContentFile createOrGet(ContentFile file);

    /** 使用乐观锁更新文件安全状态与更新时间。 */
    default ContentFile updateSecurityStatus(ContentFile file) {
        return updateSecurityStatus(file, null);
    }

    /** 同事务保留每次引擎尝试。失败只记历史，不更新最近明确结论的来源和时间。 */
    ContentFile updateSecurityStatus(ContentFile file, String engine);

    /** 统计工作空间内全部文件对象记录的字节总数，用于上传配额判断。 */
    long sumStoredBytes(UUID workspaceId);

    /** 空间资格锁后锁定引用文件，调用方随后重读生命周期并在同一事务建立关联。 */
    void lockForUse(UUID workspaceId, UUID fileId);

    /** 将指定文件标记为已确认导入，允许后续被版本引用发布。 */
    void markImported(UUID workspaceId, UUID fileId);
}
