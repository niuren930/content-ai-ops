package com.contentaiops.platform.domain.distribution;

/** 领取后的独立使用证据类型。 */
public enum ClaimEventType {
    /** 在开放窗口内领取指定版本。 */
    CLAIMED,
    /** 查看领取详情。 */
    VIEWED,
    /** 下载领取版本中的文件。 */
    DOWNLOADED,
    /** 确认已经使用该版本。 */
    CONFIRMED_USE
}
