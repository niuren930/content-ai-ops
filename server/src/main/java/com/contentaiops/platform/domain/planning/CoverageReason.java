package com.contentaiops.platform.domain.planning;

/** 候选未计入有效覆盖的稳定原因码。 */
public enum CoverageReason {
    TYPE_MISMATCH,
    ASSET_WITHDRAWN,
    VERSION_NOT_PUBLISHED,
    VERSION_NOT_CURRENT,
    LICENSE_NOT_VERIFIED,
    LICENSE_SCOPE_MISMATCH,
    LICENSE_PERIOD_MISMATCH,
    FILE_NOT_READY,
    DUPLICATE_CONTENT,
    CAPACITY_EXCEEDED
}
