package com.contentaiops.platform.domain.planning;

/** 按原因聚合的排除数量，避免页面被重复明细淹没。 */
public record CoverageExclusion(CoverageReason reason, int count) {
    /** 校验排除数量为正整数。 */
    public CoverageExclusion {
        if (count < 1) throw new IllegalArgumentException("排除数量必须为正整数");
    }
}
