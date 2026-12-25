package com.contentaiops.platform.domain.audit;

/** 审计事件结果。 */
public enum AuditOutcome {
    /** 操作成功完成。 */
    SUCCESS,
    /** 操作因认证或权限校验被拒绝。 */
    DENIED
}
