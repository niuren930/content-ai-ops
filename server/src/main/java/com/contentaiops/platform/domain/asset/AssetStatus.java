package com.contentaiops.platform.domain.asset;

/** 内容资产生命周期状态。 */
public enum AssetStatus {
    /** 草稿：资产已创建但尚未发布。 */
    DRAFT,
    /** 已发布：资产对外可见。 */
    PUBLISHED,
    /** 已下架：资产发布后被撤回。 */
    WITHDRAWN
}
