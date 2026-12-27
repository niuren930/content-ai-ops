package com.contentaiops.platform.domain.command;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * 成功命令的不可变回执，与业务和审计同事务提交；仅保存摘要和结果身份，不保存正文或会话令牌。
 * @param workspaceId 所属空间
 * @param actorId 首次请求主体
 * @param operation 业务操作，同键可在不同操作内独立使用
 * @param requestKey 调用方重试同一命令时保留的 UUID
 * @param fingerprint 服务端计算的规范化参数 SHA-256
 * @param resultId 首次成功创建的业务对象身份
 * @param requestId 首次成功请求标识
 * @param traceId 首次成功请求的链路标识
 * @param createdAt 成功时间，UTC
 */
public record CommandReceipt(
        UUID workspaceId,
        UUID actorId,
        CommandOperation operation,
        UUID requestKey,
        String fingerprint,
        UUID resultId,
        String requestId,
        String traceId,
        OffsetDateTime createdAt) {
    /** 回执必须指向明确的主体、参数和结果，失败命令不生成占位记录。 */
    public CommandReceipt {
        Objects.requireNonNull(workspaceId, "workspaceId");
        Objects.requireNonNull(actorId, "actorId");
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(resultId, "resultId");
        Objects.requireNonNull(createdAt, "createdAt");
        if (fingerprint == null || !fingerprint.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("命令参数摘要无效");
    }
    /** 同键只能重试相同参数，参数变化必须由调用方另建命令身份。 */
    public boolean matches(String candidate) {
        return fingerprint.equals(candidate);
    }
}
