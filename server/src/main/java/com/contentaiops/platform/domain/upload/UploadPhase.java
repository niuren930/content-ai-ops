package com.contentaiops.platform.domain.upload;

import java.time.OffsetDateTime;

/**
 * 服务端实际记录的上传阶段，不包含正文或内部存储路径。
 * @param id 追加阶段记录的递增序号
 * @param status 实际上传阶段代码，与 UploadJobStatus 一致
 * @param recordedAt 服务端记录时间，UTC 时刻
 */
public record UploadPhase(long id, String status, OffsetDateTime recordedAt) {}
