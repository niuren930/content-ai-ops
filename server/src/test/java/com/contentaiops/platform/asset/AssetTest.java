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

    /** 已有正式版本的资产即使历史状态为草稿也不能改名。 */
    @Test
    void renameOnlyAppliesToUnpublishedDrafts() {
        Asset draft = Asset.create(UUID.randomUUID(), "课程", CREATED_AT);
        draft.rename(" 课程一 ", CREATED_AT.plusSeconds(1));
        assertEquals("课程一", draft.title());
        assertThrows(IllegalArgumentException.class, () -> draft.rename(" ", CREATED_AT));
        draft.publish(CREATED_AT.plusMinutes(1));
        assertThrows(AssetStateException.class, () -> draft.rename("已发布", CREATED_AT));
        draft.withdraw(CREATED_AT.plusMinutes(2));
        assertThrows(AssetStateException.class, () -> draft.rename("已撤回", CREATED_AT));
        var current = Asset.reconstitute(
                UUID.randomUUID(),
                draft.workspaceId(),
                "正式版",
                AssetStatus.DRAFT,
                CREATED_AT,
                CREATED_AT,
                2L,
                UUID.randomUUID());
        assertThrows(AssetStateException.class, () -> current.rename("替换标题", CREATED_AT));
        assertEquals("正式版", current.title());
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
