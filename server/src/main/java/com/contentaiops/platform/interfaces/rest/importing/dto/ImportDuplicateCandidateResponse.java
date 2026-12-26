package com.contentaiops.platform.interfaces.rest.importing.dto;

import com.contentaiops.platform.domain.importing.ImportCandidate;
import java.util.UUID;

/** 导入行重复候选资产响应：区分同摘要重复与同名异文。 */
public record ImportDuplicateCandidateResponse(UUID assetId, String title, String status, String reason) {
    /** 将领域候选资产摘要转换为接口响应。 */
    public static ImportDuplicateCandidateResponse from(ImportCandidate candidate) {
        return new ImportDuplicateCandidateResponse(
                candidate.assetId(),
                candidate.title(),
                candidate.status(),
                candidate.reason().name());
    }
}
