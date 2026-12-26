package com.contentaiops.platform.feedback;

import static org.junit.jupiter.api.Assertions.*;

import com.contentaiops.platform.domain.feedback.Feedback;
import com.contentaiops.platform.domain.feedback.FeedbackStatus;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FeedbackTest {
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 1, 8, 0, 0, 0, ZoneOffset.UTC);

    @Test
    void closingAndRejectingRequireConclusionsAndCanBeReopened() {
        Feedback created = feedback();
        assertThrows(IllegalArgumentException.class, () -> created.close(actor(), " ", NOW));
        Feedback triaged = created.triage(actor(), "已确认场景", NOW.plusMinutes(1));
        Feedback actioned = triaged.actioned(actor(), NOW.plusMinutes(2));
        Feedback closed = actioned.close(actor(), "已补充新版并通知使用者", NOW.plusMinutes(3));
        Feedback reopened = closed.reopen(actor(), "出现新的适用范围", NOW.plusMinutes(4));

        assertEquals(FeedbackStatus.ACTIONED, actioned.status());
        assertEquals(FeedbackStatus.CLOSED, closed.status());
        assertEquals("已补充新版并通知使用者", closed.resolution());
        assertEquals(FeedbackStatus.OPEN, reopened.status());
        assertNull(reopened.closedAt());
    }

    @Test
    void rejectedFeedbackCannotCloseUntilReopened() {
        Feedback rejected = feedback().reject(actor(), "该版本不适用于该渠道", NOW.plusMinutes(1));
        assertEquals(FeedbackStatus.REJECTED, rejected.status());
        assertThrows(
                com.contentaiops.platform.domain.feedback.FeedbackStateException.class,
                () -> rejected.close(actor(), "关闭", NOW.plusMinutes(2)));
    }

    private Feedback feedback() {
        return Feedback.create(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "顾问在招生咨询中使用",
                "案例内容已过期",
                actor(),
                UUID.randomUUID(),
                NOW);
    }

    private UUID actor() {
        return UUID.fromString("00000000-0000-0000-0000-000000000001");
    }
}
