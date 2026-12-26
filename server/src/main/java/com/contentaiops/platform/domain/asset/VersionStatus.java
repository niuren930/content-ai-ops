package com.contentaiops.platform.domain.asset;

/** 内容版本生命周期状态。 */
public enum VersionStatus {
    /** 草稿：制作中，可提交审核。 */
    DRAFT,
    /** 审核中：已提交并指派审核人，等待逐项审核。 */
    IN_REVIEW,
    /** 审核退回：审核未通过并记录修改意见，需返工后创建新版本。 */
    CHANGES_REQUESTED,
    /** 审核通过：已通过内容审核，尚待许可核验或发布。 */
    APPROVED,
    /** 已发布：正式对外版本，撤回前不再允许修改。 */
    PUBLISHED,
    /** 已撤回：发布后被下架，不再对外可见。 */
    WITHDRAWN
}
