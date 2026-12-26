package com.contentaiops.platform.interfaces.rest.asset;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.contentaiops.platform.application.asset.AssetVersionApplicationService;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.domain.asset.*;
import com.contentaiops.platform.interfaces.rest.common.ApiExceptionHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.time.OffsetDateTime;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.util.unit.DataSize;

@ExtendWith(MockitoExtension.class)
class AssetVersionControllerTest {
    @Mock
    AssetVersionApplicationService versions;

    @Mock
    CurrentUser user;

    MockMvc mvc;
    final ObjectMapper json =
            new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    final UUID workspaceId = UUID.randomUUID();
    final UUID assetId = UUID.randomUUID();
    final UUID actorId = UUID.randomUUID();
    final UUID key = UUID.randomUUID();
    final VersionContent content = new VersionContent(
            "Draft",
            "guide",
            Set.of(),
            List.of(UUID.randomUUID()),
            new SourceLicense("", "", "", "", null, "", "", Set.of(), Set.of(), Set.of(), Set.of(), null, null),
            null);

    @BeforeEach
    void setup() {
        mvc = MockMvcBuilders.standaloneSetup(new AssetVersionController(versions, user))
                .setControllerAdvice(new ApiExceptionHandler(DataSize.ofMegabytes(25)))
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
                .build();
    }

    @Test
    void missingIdempotencyKeyIsRejectedBeforeAnyWrite() throws Exception {
        mvc.perform(post("/api/v1/workspaces/{workspaceId}/assets/{assetId}/versions", workspaceId, assetId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("content", content))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
        verifyNoInteractions(versions);
    }

    @Test
    void emptyFileSnapshotCannotReachTheApplicationWrite() throws Exception {
        mvc.perform(
                        post("/api/v1/workspaces/{workspaceId}/assets/{assetId}/versions", workspaceId, assetId)
                                .header("Idempotency-Key", key)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        "{\"content\":{\"title\":\"Draft\",\"typeCode\":\"guide\",\"fileIds\":[],\"sourceLicense\":{}}}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(versions);
    }

    @Test
    void validCreationUsesTheBoundKeyAndReturnsAnUnreviewedDraft() throws Exception {
        when(user.requireId()).thenReturn(actorId);
        var version = AssetVersion.create(workspaceId, assetId, 1, null, key, content, actorId, OffsetDateTime.now());
        when(versions.create(eq(workspaceId), eq(assetId), eq(key), isNull(), eq(content), eq(actorId), any()))
                .thenReturn(version);
        mvc.perform(post("/api/v1/workspaces/{workspaceId}/assets/{assetId}/versions", workspaceId, assetId)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("content", content))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.licenseStatus").value("UNKNOWN"));
    }
}
