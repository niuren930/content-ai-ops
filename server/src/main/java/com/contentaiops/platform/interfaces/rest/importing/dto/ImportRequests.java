package com.contentaiops.platform.interfaces.rest.importing.dto;

import com.contentaiops.platform.domain.upload.ConfirmAction;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

/** CSV 导入确认请求体集合。 */
public final class ImportRequests {
    private ImportRequests() {}

    /** 确认导入任务：可选提交逐行选择，未提交的行按预览建议执行。 */
    public record Confirm(@Valid List<RowDecision> decisions) {}

    /** 单行确认选择：指定采用的动作及关联或追加版本的目标资产。 */
    public record RowDecision(
            @NotNull(message = "导入行号不能为空") @Min(value = 1, message = "导入行号必须大于等于 1") Integer rowNo,
            @NotNull(message = "确认动作不能为空") ConfirmAction action,
            UUID assetId,
            UUID previousVersionId) {}
}
