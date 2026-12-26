package com.contentaiops.platform.domain.importing;

/** 重复候选资产的匹配原因。 */
public enum ImportCandidateReason {
    /** 文件摘要相同，文件已关联到该资产。 */
    DUPLICATE_CONTENT,
    /** 标题相同但文件摘要不同，不能自动覆盖。 */
    SAME_TITLE
}
