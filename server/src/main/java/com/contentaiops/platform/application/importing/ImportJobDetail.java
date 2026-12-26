package com.contentaiops.platform.application.importing;

import com.contentaiops.platform.domain.importing.ImportJob;
import com.contentaiops.platform.domain.importing.ImportRow;
import java.util.List;

/** 导入任务详情：任务本体与按原始行号排序的逐行预览/结果。 */
public record ImportJobDetail(ImportJob job, List<ImportRow> rows) {
    /** 复制行列表，避免调用方修改后影响详情。 */
    public ImportJobDetail {
        rows = List.copyOf(rows == null ? List.of() : rows);
    }
}
