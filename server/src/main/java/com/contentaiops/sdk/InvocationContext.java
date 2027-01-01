package com.contentaiops.sdk;

import java.time.Instant;
import java.util.UUID;

/** 仅宿主从已授权请求构造的只读上下文，不能用于重新授权。
 * @param workspaceId 当前空间
 * @param actorRef 触发主体引用
 * @param action 已获准的操作
 * @param scopeRef 覆盖检查传计划，专业检查传具体版本或稿件
 * @param policyRevision 覆盖检查传资格水位，专业检查传冻结类型修订
 * @param locale 语言标签
 * @param timezone 业务时区
 * @param asOf 观察时刻
 * @param ruleVersion 选定的行为版本
 * @param configRevision 空间配置修订
 * @param traceId 请求追踪号
 * @param deadline 最迟完成时间
 */
public record InvocationContext(
        UUID workspaceId,
        String actorRef,
        String action,
        UUID scopeRef,
        long policyRevision,
        String locale,
        String timezone,
        Instant asOf,
        int ruleVersion,
        long configRevision,
        String traceId,
        Instant deadline) {}
