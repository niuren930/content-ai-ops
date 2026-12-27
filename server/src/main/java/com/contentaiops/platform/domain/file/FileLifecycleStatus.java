package com.contentaiops.platform.domain.file;

/** 文件业务生命周期，与上传、安全扫描和内容处理状态分别管理。 */
public enum FileLifecycleStatus {
    /** 可按当前授权使用的文件。 */
    ACTIVE,
    /** 业务归档，保留字节、元数据和全部历史引用。 */
    ARCHIVED,
    /** 字节已物理删除，元数据作为墓碑保留，不能恢复或复用。 */
    DELETED
}
