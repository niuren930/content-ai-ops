package com.contentaiops.platform.asset;

import static com.contentaiops.platform.asset.AssetVersionTest.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.contentaiops.platform.infrastructure.mapper.AssetVersionMapper;
import com.contentaiops.platform.infrastructure.persistence.entity.AssetVersionRow;
import com.contentaiops.platform.infrastructure.persistence.repository.AssetVersionRepositoryImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AssetVersionSnapshotTest {
    @Test
    void snapshotRoundTripUsesIsoDatesEvenWhenGlobalMapperDefaultsToTimestamps() throws Exception {
        var mapper = mock(AssetVersionMapper.class);
        var json = new ObjectMapper().findAndRegisterModules();
        var repository = new AssetVersionRepositoryImpl(mapper, json);
        var original = draft();
        repository.create(original);
        var captor = ArgumentCaptor.forClass(AssetVersionRow.class);
        verify(mapper).insert(captor.capture());
        var row = captor.getValue();
        assertTrue(json.readTree(row.content)
                .path("sourceLicense")
                .path("validFrom")
                .isTextual());
        when(mapper.find(WORKSPACE, ASSET, original.id())).thenReturn(row);
        assertEquals(original, repository.find(WORKSPACE, ASSET, original.id()).orElseThrow());
        verify(mapper).attach(WORKSPACE, original.id(), FILE);
    }
}
