package com.contentaiops.platform.domain.importing;

/** 导入行预览建议结果：新建、追加、关联重复、待补证据或失败。 */
public enum ImportSuggestion {
    /** 建议新建草稿资产。 */
    CREATE_ASSET,
    /** 建议向同名草稿资产追加新版本。 */
    APPEND_VERSION,
    /** 建议关联到同摘要文件已关联的草稿资产。 */
    LINK_EXISTING,
    /** 文件已匹配，但来源或许可证据不完整，允许先保存草稿。 */
    PENDING_EVIDENCE,
    /** 字段校验、文件匹配或日期校验失败。 */
    FAILED
}
