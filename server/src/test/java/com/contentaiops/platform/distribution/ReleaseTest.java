package com.contentaiops.platform.distribution;

import static org.junit.jupiter.api.Assertions.*;

import com.contentaiops.platform.domain.distribution.Release;
import com.contentaiops.platform.domain.distribution.ReleaseStatus;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReleaseTest {
    private static final UUID WORKSPACE = UUID.randomUUID();
    private static final UUID PLAN = UUID.randomUUID();
    private static final UUID ACTOR = UUID.randomUUID();
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 1, 8, 0, 0, 0, ZoneOffset.UTC);

    @Test
    void locksOpensClosesAndInvalidatesWithoutReopening() {
        Release draft = Release.create(WORKSPACE, PLAN, UUID.randomUUID(), ACTOR, NOW);
        Release locked = draft.lock(ACTOR, NOW.plusMinutes(1));
        Release opened = locked.open(ACTOR, NOW.plusMinutes(2));
        Release closed = opened.close(ACTOR, NOW.plusMinutes(3));
        Release invalidated = closed.invalidate(ACTOR, NOW.plusMinutes(4));

        assertEquals(ReleaseStatus.DRAFT, draft.status());
        assertEquals(ReleaseStatus.LOCKED, locked.status());
        assertEquals(ReleaseStatus.OPEN, opened.status());
        assertEquals(ReleaseStatus.CLOSED, closed.status());
        assertEquals(ReleaseStatus.INVALIDATED, invalidated.status());
        assertSame(invalidated, invalidated.invalidate(ACTOR, NOW.plusMinutes(5)));
    }

    @Test
    void lockedReleaseCannotBeRevisedInPlace() {
        Release locked =
                Release.create(WORKSPACE, PLAN, UUID.randomUUID(), ACTOR, NOW).lock(ACTOR, NOW);
        assertThrows(
                com.contentaiops.platform.domain.distribution.ReleaseStateException.class,
                () -> locked.revise(ACTOR, NOW.plusMinutes(1)));
    }
}
