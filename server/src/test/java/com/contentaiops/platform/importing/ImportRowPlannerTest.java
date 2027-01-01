package com.contentaiops.platform.importing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.importing.ImportCsvParser;
import com.contentaiops.platform.application.importing.ImportRowPlanner;
import com.contentaiops.platform.domain.file.ContentFile;
import com.contentaiops.platform.domain.file.ContentProcessingStatus;
import com.contentaiops.platform.domain.file.SecurityStatus;
import com.contentaiops.platform.domain.file.UploadStatus;
import com.contentaiops.platform.domain.importing.ImportCandidate;
import com.contentaiops.platform.domain.importing.ImportCandidateReason;
import com.contentaiops.platform.domain.importing.ImportRow;
import com.contentaiops.platform.domain.importing.ImportSuggestion;
import com.contentaiops.platform.domain.upload.ConfirmAction;
import com.contentaiops.platform.domain.upload.UploadJob;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ImportRowPlannerTest {
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-01-01T00:00:00Z");
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final List<String> HEADERS = List.of(
            "external_key",
            "title",
            "type_code",
            "file_key",
            "scenario_code",
            "tags",
            "source_label",
            "license_ref",
            "valid_from",
            "valid_to");
    private static final String SHA = "a".repeat(64);
    private static final List<String> VALID_FIELDS = List.of(
            "IMP-001",
            "产品使用手册",
            "guide",
            "manual.pdf",
            "internal",
            "topic.a;topic.b",
            "自制",
            "LIC-001",
            "2027-04-01",
            "2027-04-30");

    private final ImportRowPlanner planner = new ImportRowPlanner();
    private final UUID workspaceId = UUID.randomUUID();
    private final UUID importJobId = UUID.randomUUID();
    private final UUID actorId = UUID.randomUUID();

    /** 扩展列按原名进入版本，格式错误在逐行预览时阻断，普通备注列不参与。 */
    @Test
    void importsOnlyExplicitFieldsAndRejectsAmbiguousKeys() {
        assertEquals(
                Map.of("SKU", "001", "年级", "初一"),
                ImportRowPlanner.businessFields(
                        Map.of("field.SKU", " 001 ", "field.年级", "初一", "field.颜色", "", "内部备注", "不导入")));
        assertThrows(
                IllegalArgumentException.class,
                () -> ImportRowPlanner.businessFields(Map.of("field.SKU", "A", "field. SKU", "B")));
        var headers = new ArrayList<>(HEADERS);
        headers.add("field.SKU");
        var fields = new ArrayList<>(VALID_FIELDS);
        fields.add("X".repeat(257));
        var rows = planner.planRows(
                workspaceId,
                importJobId,
                headers,
                List.of(record(2, fields)),
                planner.resolveMapping(headers, null),
                List.of(),
                ZONE,
                new Lookup(),
                NOW);
        assertEquals(ImportSuggestion.FAILED, rows.getFirst().suggestedResult());
        assertEquals("INVALID_FIELD", rows.getFirst().validationCode());
    }

    @Test
    void suggestsCreateAssetAndConvertsBusinessDatesInWorkspaceZone() {
        UUID fileId = UUID.randomUUID();
        UploadJob job = readyJob("manual.pdf", fileId, SHA, NOW);
        Lookup lookup = new Lookup().file(fileId, file(fileId, SecurityStatus.NOT_SCANNED));
        Map<String, String> mapping = planner.resolveMapping(HEADERS, null);

        List<ImportRow> rows = planner.planRows(
                workspaceId,
                importJobId,
                HEADERS,
                List.of(record(2, VALID_FIELDS)),
                mapping,
                List.of(job),
                ZONE,
                lookup,
                NOW);

        ImportRow row = rows.get(0);
        assertEquals(ImportSuggestion.CREATE_ASSET, row.suggestedResult());
        assertEquals(ConfirmAction.CREATE_ASSET, row.suggestedAction());
        assertEquals(job.id(), row.uploadJobId());
        assertEquals(fileId, row.fileObjectId());
        assertEquals("manual.pdf", row.matchedFileName());
        assertEquals(List.of("topic.a", "topic.b"), row.tags());
        assertEquals(OffsetDateTime.parse("2027-03-31T16:00:00Z"), row.validFrom());
        assertEquals(OffsetDateTime.parse("2027-04-30T16:00:00Z"), row.validUntil());
        assertTrue(row.missingEvidence().isEmpty());
        assertEquals("", row.validationCode());
        assertNull(row.suggestedAssetId());
    }

    @Test
    void suggestsPendingEvidenceAndKeepsSameTitleAppendAction() {
        UUID fileId = UUID.randomUUID();
        UUID assetId = UUID.randomUUID();
        UploadJob job = readyJob("manual.pdf", fileId, SHA, NOW);
        Lookup lookup = new Lookup()
                .file(fileId, file(fileId, SecurityStatus.NOT_SCANNED))
                .title("产品使用手册", List.of(candidate(assetId, "产品使用手册", "DRAFT", ImportCandidateReason.SAME_TITLE)));
        List<String> fields = List.of("IMP-001", "产品使用手册", "guide", "manual.pdf", "internal", "", "", "", "", "");

        ImportRow row = planSingle(lookup, List.of(job), fields);

        assertEquals(ImportSuggestion.PENDING_EVIDENCE, row.suggestedResult());
        assertEquals(ConfirmAction.APPEND_VERSION, row.suggestedAction());
        assertEquals(assetId, row.suggestedAssetId());
        assertEquals(List.of("source_label", "license_ref", "valid_from", "valid_to"), row.missingEvidence());
    }

    @Test
    void suggestsLinkExistingForDuplicateDigestAndSkipsNonDraftCandidates() {
        UUID fileId = UUID.randomUUID();
        UUID duplicateAsset = UUID.randomUUID();
        UUID publishedTitleAsset = UUID.randomUUID();
        UploadJob job = readyJob("manual.pdf", fileId, SHA, NOW);
        Lookup duplicateLookup = new Lookup()
                .file(fileId, file(fileId, SecurityStatus.NOT_SCANNED))
                .byFile(
                        fileId,
                        List.of(candidate(duplicateAsset, "旧手册", "DRAFT", ImportCandidateReason.DUPLICATE_CONTENT)))
                .title(
                        "产品使用手册",
                        List.of(candidate(
                                publishedTitleAsset, "产品使用手册", "PUBLISHED", ImportCandidateReason.SAME_TITLE)));

        ImportRow duplicateRow = planSingle(duplicateLookup, List.of(job), VALID_FIELDS);

        assertEquals(ImportSuggestion.LINK_EXISTING, duplicateRow.suggestedResult());
        assertEquals(ConfirmAction.LINK_EXISTING, duplicateRow.suggestedAction());
        assertEquals(duplicateAsset, duplicateRow.suggestedAssetId());
        assertEquals(2, duplicateRow.duplicateCandidates().size());
        assertEquals(
                ImportCandidateReason.DUPLICATE_CONTENT,
                duplicateRow.duplicateCandidates().get(0).reason());

        Lookup publishedOnly = new Lookup()
                .file(fileId, file(fileId, SecurityStatus.NOT_SCANNED))
                .title(
                        "产品使用手册",
                        List.of(candidate(
                                publishedTitleAsset, "产品使用手册", "PUBLISHED", ImportCandidateReason.SAME_TITLE)));
        ImportRow publishedRow = planSingle(publishedOnly, List.of(job), VALID_FIELDS);
        assertEquals(ImportSuggestion.CREATE_ASSET, publishedRow.suggestedResult());
        assertEquals(ConfirmAction.CREATE_ASSET, publishedRow.suggestedAction());
        assertNull(publishedRow.suggestedAssetId());
        assertEquals(1, publishedRow.duplicateCandidates().size());
    }

    @Test
    void keepsDraftSuggestionWhenDuplicateCandidatesExceedDisplayLimit() {
        UUID fileId = UUID.randomUUID();
        UUID draftAsset = UUID.randomUUID();
        UploadJob job = readyJob("manual.pdf", fileId, SHA, NOW);
        List<ImportCandidate> publishedDuplicates = new ArrayList<>();
        for (int index = 0; index < 10; index++) {
            publishedDuplicates.add(
                    candidate(UUID.randomUUID(), "已发布" + index, "PUBLISHED", ImportCandidateReason.DUPLICATE_CONTENT));
        }
        Lookup lookup = new Lookup()
                .file(fileId, file(fileId, SecurityStatus.NOT_SCANNED))
                .byFile(fileId, publishedDuplicates)
                .title("产品使用手册", List.of(candidate(draftAsset, "产品使用手册", "DRAFT", ImportCandidateReason.SAME_TITLE)));

        ImportRow row = planSingle(lookup, List.of(job), VALID_FIELDS);

        assertEquals(ImportSuggestion.APPEND_VERSION, row.suggestedResult());
        assertEquals(ConfirmAction.APPEND_VERSION, row.suggestedAction());
        assertEquals(draftAsset, row.suggestedAssetId());
        assertEquals(10, row.duplicateCandidates().size());
    }

    @Test
    void failsRowsWithMissingFieldsInvalidValuesDatesAndDuplicateKeys() {
        UUID fileA = UUID.randomUUID();
        UUID fileB = UUID.randomUUID();
        UploadJob jobA = readyJob("a.pdf", fileA, SHA, NOW);
        UploadJob jobB = readyJob("b.pdf", fileB, "b".repeat(64), NOW);
        Lookup lookup = new Lookup()
                .file(fileA, file(fileA, SecurityStatus.NOT_SCANNED))
                .file(fileB, file(fileB, SecurityStatus.NOT_SCANNED));
        Map<String, String> mapping = planner.resolveMapping(HEADERS, null);
        List<String> missingTitle =
                List.of("IMP-010", "", "guide", "a.pdf", "internal", "", "自制", "LIC-1", "2027-04-01", "2027-04-30");
        List<String> invalidType =
                List.of("IMP-011", "标题", "bad type", "a.pdf", "", "", "自制", "LIC-1", "2027-04-01", "2027-04-30");
        List<String> invalidDate =
                List.of("IMP-012", "标题", "guide", "a.pdf", "", "", "自制", "LIC-1", "2027/04/01", "2027-04-30");
        List<String> invalidRange =
                List.of("IMP-013", "标题", "guide", "a.pdf", "", "", "自制", "LIC-1", "2027-05-01", "2027-04-01");
        List<String> pathKey =
                List.of("IMP-014", "标题", "guide", "../secret.pdf", "", "", "自制", "LIC-1", "2027-04-01", "2027-04-30");
        List<String> validA =
                List.of("IMP-015", "标题A", "guide", "a.pdf", "", "", "自制", "LIC-1", "2027-04-01", "2027-04-30");
        List<String> duplicateExternal =
                List.of("IMP-015", "标题B", "guide", "b.pdf", "", "", "自制", "LIC-1", "2027-04-01", "2027-04-30");
        List<String> duplicateFile =
                List.of("IMP-016", "标题C", "guide", "a.pdf", "", "", "自制", "LIC-1", "2027-04-01", "2027-04-30");
        List<String> mismatch = List.of("IMP-017", "标题D", "guide");

        List<ImportRow> rows = planner.planRows(
                workspaceId,
                importJobId,
                HEADERS,
                List.of(
                        record(2, missingTitle),
                        record(3, invalidType),
                        record(4, invalidDate),
                        record(5, invalidRange),
                        record(6, pathKey),
                        record(7, validA),
                        record(8, duplicateExternal),
                        record(9, duplicateFile),
                        record(10, mismatch)),
                mapping,
                List.of(jobA, jobB),
                ZONE,
                lookup,
                NOW);

        assertEquals("MISSING_FIELD", rows.get(0).validationCode());
        assertEquals(List.of("title"), rows.get(0).missingFields());
        assertEquals(ImportSuggestion.FAILED, rows.get(0).suggestedResult());
        assertNull(rows.get(0).suggestedAction());
        assertEquals("INVALID_FIELD", rows.get(1).validationCode());
        assertEquals("INVALID_DATE", rows.get(2).validationCode());
        assertEquals("INVALID_DATE_RANGE", rows.get(3).validationCode());
        assertEquals("INVALID_FILE_KEY", rows.get(4).validationCode());
        assertEquals(ImportSuggestion.CREATE_ASSET, rows.get(5).suggestedResult());
        assertEquals("DUPLICATE_EXTERNAL_KEY", rows.get(6).validationCode());
        assertEquals("DUPLICATE_FILE_KEY", rows.get(7).validationCode());
        assertEquals("COLUMN_COUNT_MISMATCH", rows.get(8).validationCode());
    }

    @Test
    void failsUnmatchedAmbiguousFailedAndBlockedFiles() {
        UUID fileId = UUID.randomUUID();
        UUID otherFileId = UUID.randomUUID();
        UploadJob ready = readyJob("same.pdf", fileId, SHA, NOW);
        UploadJob otherReady = readyJob("same.pdf", otherFileId, "c".repeat(64), NOW.plusSeconds(1));
        UploadJob quarantined = UploadJob.quarantined(
                workspaceId,
                UUID.randomUUID(),
                "bad.pdf",
                "application/pdf",
                actorId,
                NOW,
                "text/plain",
                "ENCRYPTED_FILE",
                "文件已加密");
        UploadJob failed = UploadJob.failed(
                workspaceId, UUID.randomUUID(), "broken.txt", "text/plain", actorId, NOW, "", "EMPTY_FILE", "文件为空");
        UUID infectedFile = UUID.randomUUID();
        UploadJob infectedJob = readyJob("infected.txt", infectedFile, "d".repeat(64), NOW);
        Lookup lookup = new Lookup()
                .file(fileId, file(fileId, SecurityStatus.NOT_SCANNED))
                .file(otherFileId, file(otherFileId, SecurityStatus.NOT_SCANNED))
                .file(infectedFile, file(infectedFile, SecurityStatus.INFECTED));
        Map<String, String> mapping = planner.resolveMapping(HEADERS, null);

        List<ImportRow> rows = planner.planRows(
                workspaceId,
                importJobId,
                HEADERS,
                List.of(
                        record(2, validFields("IMP-001", "ghost.pdf")),
                        record(3, validFields("IMP-002", "same.pdf")),
                        record(4, validFields("IMP-003", "bad.pdf")),
                        record(5, validFields("IMP-004", "broken.txt")),
                        record(6, validFields("IMP-005", "infected.txt"))),
                mapping,
                List.of(ready, otherReady, quarantined, failed, infectedJob),
                ZONE,
                lookup,
                NOW);

        assertEquals("FILE_NOT_FOUND", rows.get(0).validationCode());
        assertTrue(rows.get(0).validationMessage().contains("ghost.pdf"));
        assertEquals("AMBIGUOUS_FILE_KEY", rows.get(1).validationCode());
        assertEquals("FILE_QUARANTINED", rows.get(2).validationCode());
        assertTrue(rows.get(2).validationMessage().contains("文件已加密"));
        assertEquals("FILE_PRECHECK_FAILED", rows.get(3).validationCode());
        assertEquals("FILE_BLOCKED", rows.get(4).validationCode());
    }

    @Test
    void matchesLatestReadyJobForSameContentAndFallsBackToImportedJob() {
        UUID fileId = UUID.randomUUID();
        UploadJob older = readyJob("manual.pdf", fileId, SHA, NOW);
        UploadJob newer = readyJob("manual.pdf", fileId, SHA, NOW.plusSeconds(5));
        ImportRow picked = planSingle(
                new Lookup().file(fileId, file(fileId, SecurityStatus.NOT_SCANNED)),
                List.of(newer, older),
                VALID_FIELDS);
        assertEquals(newer.id(), picked.uploadJobId());

        UploadJob imported = readyJob("manual.pdf", fileId, SHA, NOW);
        imported.confirm(ConfirmAction.CREATE_ASSET, UUID.randomUUID(), null, NOW.plusSeconds(1));
        ImportRow fallback = planSingle(
                new Lookup().file(fileId, file(fileId, SecurityStatus.NOT_SCANNED)), List.of(imported), VALID_FIELDS);
        assertEquals(imported.id(), fallback.uploadJobId());
    }

    @Test
    void resolvesExplicitMappingAndChineseAliases() {
        List<String> chineseHeaders = List.of("外部键", "标题", "资料类型", "文件名", "场景编码", "标签", "来源", "许可编号", "开始日期", "结束日期");
        Map<String, String> aliasMapping = planner.resolveMapping(chineseHeaders, null);
        assertEquals("外部键", aliasMapping.get("external_key"));
        assertEquals("资料类型", aliasMapping.get("type_code"));
        assertEquals("结束日期", aliasMapping.get("valid_to"));

        List<String> customHeaders = List.of("Key", "Name", "Kind", "File", "Src", "Lic", "Start", "End");
        Map<String, String> explicit = Map.of(
                "external_key",
                "Key",
                "title",
                "Name",
                "type_code",
                "Kind",
                "file_key",
                "File",
                "source_label",
                "Src",
                "license_ref",
                "Lic",
                "valid_from",
                "Start",
                "valid_to",
                "End");
        Map<String, String> resolved = planner.resolveMapping(customHeaders, explicit);
        assertEquals("Name", resolved.get("title"));
        assertEquals("End", resolved.get("valid_to"));

        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> planner.resolveMapping(customHeaders, Map.of("unknown", "Name")));
        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> planner.resolveMapping(customHeaders, Map.of("title", "Missing")));
        assertThrows(
                ApplicationExceptions.BadRequest.class,
                () -> planner.resolveMapping(customHeaders, Map.of("title", "Name", "file_key", "Name")));
        assertThrows(
                ApplicationExceptions.BadRequest.class, () -> planner.resolveMapping(List.of("Key", "Name"), null));
    }

    private ImportRow planSingle(Lookup lookup, List<UploadJob> jobs, List<String> fields) {
        Map<String, String> mapping = planner.resolveMapping(HEADERS, null);
        return planner.planRows(
                        workspaceId, importJobId, HEADERS, List.of(record(2, fields)), mapping, jobs, ZONE, lookup, NOW)
                .get(0);
    }

    private List<String> validFields(String externalKey, String fileKey) {
        List<String> fields = new ArrayList<>(VALID_FIELDS);
        fields.set(0, externalKey);
        fields.set(3, fileKey);
        return fields;
    }

    private ImportCsvParser.RawRecord record(int rowNo, String... fields) {
        return record(rowNo, List.of(fields));
    }

    private ImportCsvParser.RawRecord record(int rowNo, List<String> fields) {
        return new ImportCsvParser.RawRecord(rowNo, fields);
    }

    private UploadJob readyJob(String name, UUID fileId, String sha, OffsetDateTime createdAt) {
        return UploadJob.ready(
                workspaceId,
                UUID.randomUUID(),
                name,
                "text/plain",
                actorId,
                createdAt,
                fileId,
                5,
                "text/plain",
                "text/plain",
                sha,
                null);
    }

    private ContentFile file(UUID id, SecurityStatus status) {
        return ContentFile.reconstitute(
                id,
                workspaceId,
                "file.txt",
                5,
                "text/plain",
                SHA,
                "obj-" + id,
                UploadStatus.UPLOADED,
                status,
                ContentProcessingStatus.NOT_STARTED,
                1,
                NOW);
    }

    private ImportCandidate candidate(UUID assetId, String title, String status, ImportCandidateReason reason) {
        return new ImportCandidate(assetId, title, status, reason);
    }

    private static final class Lookup implements ImportRowPlanner.CandidateLookup {
        private final Map<UUID, ContentFile> files = new HashMap<>();
        private final Map<UUID, List<ImportCandidate>> byFile = new HashMap<>();
        private final Map<String, List<ImportCandidate>> byTitle = new HashMap<>();

        Lookup file(UUID id, ContentFile file) {
            files.put(id, file);
            return this;
        }

        Lookup byFile(UUID id, List<ImportCandidate> candidates) {
            byFile.put(id, new ArrayList<>(candidates));
            return this;
        }

        Lookup title(String title, List<ImportCandidate> candidates) {
            byTitle.put(title, new ArrayList<>(candidates));
            return this;
        }

        @Override
        public List<ImportCandidate> byFile(UUID fileId) {
            return byFile.getOrDefault(fileId, List.of());
        }

        @Override
        public List<ImportCandidate> byTitle(String title) {
            return byTitle.getOrDefault(title, List.of());
        }

        @Override
        public ContentFile findFile(UUID fileId) {
            return files.get(fileId);
        }
    }
}
