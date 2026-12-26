package com.contentaiops.platform.domain.distribution;

/** 人工渠道回执的核验结论。 */
public enum ReceiptStatus {
    /** 已核验渠道身份、版本、入口和证据。 */
    VERIFIED,
    /** 核验发现问题，不能据此开放清单。 */
    REJECTED
}
