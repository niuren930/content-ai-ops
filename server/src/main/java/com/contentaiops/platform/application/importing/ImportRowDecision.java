package com.contentaiops.platform.application.importing;

import com.contentaiops.platform.domain.upload.ConfirmAction;
import java.util.UUID;

/** 用户对单个导入行提交的确认选择；未提交选择的行按预览建议动作处理。 */
public record ImportRowDecision(int rowNo, ConfirmAction action, UUID assetId, UUID previousVersionId) {}
