package com.contentaiops.platform.asset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.contentaiops.platform.domain.DomainMessages;
import com.contentaiops.platform.domain.asset.Asset;
import com.contentaiops.platform.domain.asset.AssetStateException;
import com.contentaiops.platform.domain.asset.AssetStatus;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AssetTest {
    private static final OffsetDateTime CREATED_AT = OffsetDateTime.of(2026, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    @Test
    void publishUpdatesStatusAndTimestampWithoutChangingVersion() {
        Asset asset = Asset.create(UUID.randomUUID(), " Lesson ", CREATED_AT);
        OffsetDateTime publishedAt = CREATED_AT.plusMinutes(5);

        asset.publish(publishedAt);

        assertEquals("Lesson", asset.title());
        assertEquals(AssetStatus.PUBLISHED, asset.status());
        assertEquals(publishedAt, asset.updatedAt());
        assertEquals(0L, asset.lockVersion());
    }

    @Test
    void rejectsInvalidStateTransitions() {
        Asset asset = Asset.create(UUID.randomUUID(), "Lesson", CREATED_AT);

        AssetStateException exception =
                assertThrows(AssetStateException.class, () -> asset.withdraw(CREATED_AT.plusMinutes(1)));
        assertEquals(
                DomainMessages.assetStateNotAllowed(DomainMessages.ASSET_WITHDRAW_ACTION, AssetStatus.DRAFT),
                exception.getMessage());
    }
}
