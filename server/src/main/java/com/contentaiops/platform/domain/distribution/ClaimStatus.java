package com.contentaiops.platform.domain.distribution;

/** 受控领取记录状态。 */
public enum ClaimStatus {
    /** 有效领取，但每次访问仍须重新校验清单和版本。 */
    ACTIVE,
    /** 因版本或清单撤回而永久失效。 */
    INVALIDATED
}
