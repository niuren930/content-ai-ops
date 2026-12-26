package com.contentaiops.platform.infrastructure.persistence.entity;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 导入行持久化行，对应 import_row 表；JSONB 列以字符串文本读写。 */
public class ImportRowRow {
    public UUID id;
    public UUID workspaceId;
    public UUID importJobId;
    public int rowNo;
    public String externalKey;
    public String rawDataJson;
    public String title;
    public String typeCode;
    public String fileKey;
    public String scenarioCode;
    public String tagsJson;
    public String sourceLabel;
    public String licenseRef;
    public String validFromRaw;
    public String validToRaw;
    public OffsetDateTime validFrom;
    public OffsetDateTime validUntil;
    public UUID uploadJobId;
    public UUID fileObjectId;
    public String matchedFileName;
    public String duplicateCandidatesJson;
    public String missingFieldsJson;
    public String missingEvidenceJson;
    public String validationCode;
    public String validationMessage;
    public String suggestedAction;
    public String suggestedResult;
    public UUID suggestedAssetId;
    public String chosenAction;
    public UUID targetAssetId;
    public UUID previousVersionId;
    public String resultStatus;
    public String resultCode;
    public String resultMessage;
    public UUID resultAssetId;
    public UUID resultVersionId;
    public UUID resultFileId;
    public OffsetDateTime createdAt;
    public OffsetDateTime updatedAt;
}
