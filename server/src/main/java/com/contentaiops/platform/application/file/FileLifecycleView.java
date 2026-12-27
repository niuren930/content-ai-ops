package com.contentaiops.platform.application.file;

import com.contentaiops.platform.domain.file.FileLifecycleStatus;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 文件生命周期视图，仅提供业务元数据，不暴露存储路径或他人业务对象标识。
 * @param fileId 文件对象身份
 * @param originalName 原始文件名
 * @param sizeBytes 原始内容字节数，墓碑保留历史值
 * @param sha256 服务端内容摘要
 * @param mimeType 可信内容类型
 * @param lifecycleStatus 当前业务生命周期
 * @param securityStatus 当前安全扫描状态，恢复不改变判定
 * @param lockVersion 文件共享并发版本
 * @param createdAt 创建时间，UTC
 * @param updatedAt 最近更新时间，UTC
 * @param archivedAt 最近归档时间，UTC，可为空
 * @param retainedUntil 当前策略允许清理的最早时刻，UTC
 * @param archiveBlockers 归档的冻结引用阻断类型
 * @param deletionBlockers 物理清理的全部引用与策略阻断类型
 * @param canManage 当前用户是否具备本对象的写入范围
 * @param canPurge 是否具备管理员和内容写权限、满足保留策略且没有引用，仍须二次确认
 */
public record FileLifecycleView(
        UUID fileId,
        String originalName,
        long sizeBytes,
        String sha256,
        String mimeType,
        FileLifecycleStatus lifecycleStatus,
        String securityStatus,
        long lockVersion,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        OffsetDateTime archivedAt,
        OffsetDateTime retainedUntil,
        List<String> archiveBlockers,
        List<String> deletionBlockers,
        boolean canManage,
        boolean canPurge) {}
