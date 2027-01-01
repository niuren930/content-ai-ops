package com.contentaiops.platform.infrastructure.persistence.entity;

/** 复用附件元数据投影，只允许从数据库读取有限片段。 */
public class TextHitRow extends AssetFileRow {
    /** 已授权的关联内容名称。 */
    public String assetTitle;
    /** 首处命中前最多 64 字符。 */
    public String beforeText;
    /** 命中的原始大小写。 */
    public String matched;
    /** 首处命中后最多 96 字符。 */
    public String afterText;
    /** 提取过程发生截断。 */
    public boolean partial;
    /** 仅在成员能同时看到本版本及其文件时返回当前正式版号。 */
    public Integer currentVersion;
    /** OCR 命中页，从 1 开始。 */
    public Integer ocrPage;
    /** 命中页的词置信度均值。 */
    public Integer ocrConfidence;
}
