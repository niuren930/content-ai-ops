package com.contentaiops.platform.application.file;

import com.contentaiops.platform.domain.file.DocumentText;
import java.util.Set;

/** 调度和查询共享同一部署能力，无需提前调用解析器。
 * @param ocr 是否启用扫描件本地识别
 */
public record TextIndexPolicy(boolean ocr) {
    /** 限定当前允许提取和展示进度的格式。 */
    public Set<String> formats() {
        return DocumentText.formats(ocr);
    }
}
