package com.contentaiops.platform.distribution;

import static org.junit.jupiter.api.Assertions.*;

import com.contentaiops.platform.domain.distribution.Claim;
import com.contentaiops.platform.domain.distribution.ClaimStatus;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ClaimTest {
    @Test
    void invalidationIsPermanentAndChangesOnlyStatusMetadata() {
        OffsetDateTime now = OffsetDateTime.of(2026, 12, 1, 8, 0, 0, 0, ZoneOffset.UTC);
        Claim active = Claim.create(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "consultants",
                UUID.randomUUID(),
                UUID.randomUUID(),
                now);
        Claim invalidated = active.invalidate("版本已撤回", now.plusMinutes(1));

        assertEquals(ClaimStatus.ACTIVE, active.status());
        assertEquals(ClaimStatus.INVALIDATED, invalidated.status());
        assertEquals("版本已撤回", invalidated.invalidationReason());
        assertSame(invalidated, invalidated.invalidate("其他原因", now.plusMinutes(2)));
    }
}
