package com.contentaiops.platform.domain.planning;

/** 候选未计入有效覆盖的稳定原因码。 */
public enum CoverageReason {
    TYPE_MISMATCH,
    /** 版本未提供全部业务字段或值不同。 */
    FIELD_MISMATCH,
    /** 旧版本未通过需求冻结的附加审核条件。 */
    REVIEW_RULE_MISMATCH,
    /** 同批次已有其他需求独占该内容，或当前独占需求要求尚未分配的内容。 */
    ALREADY_ALLOCATED,
    ASSET_WITHDRAWN,
    VERSION_NOT_PUBLISHED,
    VERSION_NOT_CURRENT,
    LICENSE_NOT_VERIFIED,
    LICENSE_SCOPE_MISMATCH,
    LICENSE_PERIOD_MISMATCH,
    FILE_NOT_READY,
    DUPLICATE_CONTENT,
    CAPACITY_EXCEEDED,
    /** 附加行业规则判定不符。 */
    INDUSTRY_MISMATCH,
    /** 附加规则缺少明确证据。 */
    INDUSTRY_REVIEW
}
