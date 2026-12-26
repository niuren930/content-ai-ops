package com.contentaiops.platform.planning;

import static org.junit.jupiter.api.Assertions.*;

import com.contentaiops.platform.domain.planning.*;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class GapTest {
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 1, 8, 0, 0, 0, ZoneOffset.UTC);

    @Test
    void reservationCannotOverdrawAndCancellationReleasesIt() {
        Gap gap = initial(2);
        Gap reserved = gap.reserve(2, NOW);
        assertEquals(0, reserved.availableForOrder());
        assertThrows(PlanningStateException.class, () -> reserved.reserve(1, NOW.plusMinutes(1)));
        Gap released = reserved.release(1, NOW.plusMinutes(2));
        assertEquals(1, released.availableForOrder());
        Gap fulfilled = released.fulfill(1, NOW.plusMinutes(3));
        assertEquals(0, fulfilled.reservedQuantity());
        assertEquals(1, fulfilled.fulfilledQuantity());
        assertEquals(1, fulfilled.availableForOrder());
    }

    @Test
    void reopeningKeepsLastClosedTimeAndNewRunResetsFulfilledBaseline() {
        Gap closed =
                initial(2).synchronizeRun(UUID.randomUUID(), UUID.randomUUID(), 0, "consultants", NOW.plusHours(1));
        assertEquals(GapStatus.CLOSED, closed.status());
        OffsetDateTime firstClosed = closed.closedAt();
        Gap reopened = closed.synchronizeRun(UUID.randomUUID(), UUID.randomUUID(), 2, "consultants", NOW.plusHours(2));
        assertEquals(GapStatus.OPEN, reopened.status());
        assertEquals(2, reopened.episode());
        assertEquals(firstClosed, reopened.lastClosedAt());
        assertNull(reopened.closedAt());
        Gap fulfilled = reopened.reserve(1, NOW.plusHours(3)).fulfill(1, NOW.plusHours(4));
        assertEquals(1, fulfilled.fulfilledQuantity());
        Gap nextBaseline =
                fulfilled.synchronizeRun(UUID.randomUUID(), UUID.randomUUID(), 1, "consultants", NOW.plusHours(5));
        assertEquals(0, nextBaseline.fulfilledQuantity());
        assertEquals(1, nextBaseline.availableForOrder());
    }

    private static Gap initial(int missing) {
        return Gap.createForRun(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "guide",
                "consultants",
                missing,
                NOW);
    }
}
