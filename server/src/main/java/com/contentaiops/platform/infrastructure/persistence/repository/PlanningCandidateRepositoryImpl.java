package com.contentaiops.platform.infrastructure.persistence.repository;

import com.contentaiops.platform.application.port.out.planning.PlanningCandidateRepository;
import com.contentaiops.platform.domain.asset.AssetStatus;
import com.contentaiops.platform.domain.asset.LicenseStatus;
import com.contentaiops.platform.domain.asset.VersionContent;
import com.contentaiops.platform.domain.asset.VersionStatus;
import com.contentaiops.platform.domain.planning.CoverageCandidate;
import com.contentaiops.platform.infrastructure.mapper.PlanningCandidateMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class PlanningCandidateRepositoryImpl implements PlanningCandidateRepository {
    private final PlanningCandidateMapper mapper;
    private final ObjectMapper json;

    public PlanningCandidateRepositoryImpl(PlanningCandidateMapper mapper, ObjectMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    @Override
    public List<CoverageCandidate> list(UUID workspaceId) {
        return mapper.list(workspaceId).stream()
                .filter(row -> row.versionId != null && row.content != null)
                .map(row -> new CoverageCandidate(
                        row.assetId,
                        row.assetTitle,
                        AssetStatus.valueOf(row.assetStatus),
                        row.versionId,
                        row.currentVersion,
                        VersionStatus.valueOf(row.versionStatus),
                        LicenseStatus.valueOf(row.licenseStatus),
                        readContent(row.content),
                        row.logicalDigest == null ? "" : row.logicalDigest,
                        row.filesSafe,
                        row.versionCreatedAt))
                .toList();
    }

    private VersionContent readContent(String value) {
        try {
            return json.readValue(value, VersionContent.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("覆盖候选版本内容无法读取", exception);
        }
    }
}
