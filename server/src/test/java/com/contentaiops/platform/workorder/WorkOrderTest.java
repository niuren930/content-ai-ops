package com.contentaiops.platform.workorder;

import static org.junit.jupiter.api.Assertions.*;

import com.contentaiops.platform.domain.asset.SourceLicense;
import com.contentaiops.platform.domain.workorder.*;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import org.junit.jupiter.api.Test;

class WorkOrderTest {
    private static final UUID WORKSPACE = UUID.randomUUID();
    private static final UUID PRODUCER = UUID.randomUUID();
    private static final UUID REVIEWER = UUID.randomUUID();
    private static final UUID OPERATOR = UUID.randomUUID();
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 1, 8, 0, 0, 0, ZoneOffset.UTC);
    private static final List<String> ITEMS = List.of("CONTENT_CORRECT", "FORMAT_READABLE");

    @Test
    void returnKeepsOldVersionAndNewSubmissionCanBeApprovedThenPublished() {
        WorkOrder assigned = order();
        WorkOrder working = assigned.accept(PRODUCER, NOW.plusHours(1));
        DeliverableVersion first = deliverable(working, 1, UUID.randomUUID(), PRODUCER);
        WorkOrder firstSubmitted = working.submitted(first.id(), PRODUCER, NOW.plusHours(2));
        Map<String, ReviewCheck> returnChecks = Map.of(
                "CONTENT_CORRECT", ReviewCheck.ISSUE,
                "FORMAT_READABLE", ReviewCheck.PASS);
        DeliverableReview returned = DeliverableReview.create(
                WORKSPACE, firstSubmitted.id(), first, REVIEWER, false, "需要补充案例依据", returnChecks, NOW.plusHours(3));
        DeliverableVersion firstReturned = first.reviewed(false);
        WorkOrder returnedOrder = firstSubmitted.reviewed(false, REVIEWER, NOW.plusHours(3));
        assertEquals(DeliverableStatus.CHANGES_REQUESTED, firstReturned.status());
        assertEquals(WorkOrderStatus.CHANGES_REQUESTED, returnedOrder.status());
        assertEquals("需要补充案例依据", returned.reason());

        DeliverableVersion second = deliverable(returnedOrder, 2, UUID.randomUUID(), PRODUCER);
        WorkOrder secondSubmitted = returnedOrder.submitted(second.id(), PRODUCER, NOW.plusHours(4));
        DeliverableReview approved = DeliverableReview.create(
                WORKSPACE,
                secondSubmitted.id(),
                second,
                REVIEWER,
                true,
                "逐项检查通过",
                Map.of("CONTENT_CORRECT", ReviewCheck.PASS, "FORMAT_READABLE", ReviewCheck.PASS),
                NOW.plusHours(5));
        WorkOrder approvedOrder = secondSubmitted.reviewed(true, REVIEWER, NOW.plusHours(5));
        assertEquals(second.id(), approvedOrder.approvedDeliverableId());
        assertTrue(approved.approved());
        UUID versionId = UUID.randomUUID();
        WorkOrder published = approvedOrder.published(versionId, OPERATOR, NOW.plusHours(6));
        assertEquals(WorkOrderStatus.PUBLISHED, published.status());
        assertEquals(versionId, published.publishedVersionId());
        assertEquals(1, first.submissionNumber());
        assertEquals(2, second.submissionNumber());
        assertThrows(WorkOrderStateException.class, () -> published.cancel("迟到取消", OPERATOR, NOW.plusHours(7)));
    }

    @Test
    void makerCannotReviewOwnDeliverableAndMissingEvidenceIsRejected() {
        WorkOrder working = order().accept(PRODUCER, NOW.plusHours(1));
        UUID missingEvidence = UUID.randomUUID();
        UUID fileId = UUID.randomUUID();
        assertThrows(
                IllegalArgumentException.class,
                () -> DeliverableVersion.create(
                        WORKSPACE,
                        working.id(),
                        1,
                        missingEvidence,
                        "稿件",
                        List.of(fileId),
                        Map.of(fileId, "a".repeat(64)),
                        license(),
                        Map.of("CONTENT_CORRECT", "只有一项证据"),
                        "",
                        ITEMS,
                        PRODUCER,
                        NOW));
        DeliverableVersion valid = deliverable(working, 1, UUID.randomUUID(), PRODUCER);
        assertThrows(
                WorkOrderStateException.class,
                () -> DeliverableReview.create(
                        WORKSPACE,
                        working.id(),
                        valid,
                        PRODUCER,
                        true,
                        "自审",
                        Map.of("CONTENT_CORRECT", ReviewCheck.PASS, "FORMAT_READABLE", ReviewCheck.PASS),
                        NOW));
        WorkOrder submitted = working.submitted(valid.id(), PRODUCER, NOW.plusHours(2));
        assertThrows(WorkOrderStateException.class, () -> submitted.reviewed(true, PRODUCER, NOW.plusHours(3)));
    }

    @Test
    void workOrderFixesOneDeliverableUnitAndDueDateWithinFrozenRequirementDeadline() {
        assertThrows(IllegalArgumentException.class, () -> order(2, NOW.plusDays(5), NOW.plusDays(6)));
        assertThrows(IllegalArgumentException.class, () -> order(1, NOW.plusDays(7), NOW.plusDays(6)));
    }

    private static WorkOrder order() {
        return order(1, NOW.plusDays(5), NOW.plusDays(6));
    }

    private static WorkOrder order(int quantity, OffsetDateTime dueAt, OffsetDateTime requirementDeadlineAt) {
        return WorkOrder.create(
                WORKSPACE,
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                WorkOrderPath.CREATE,
                "期中案例",
                "case",
                Map.of(),
                null,
                "PDF",
                quantity,
                "EXTERNAL",
                "consultants",
                "LOCAL",
                "CN",
                NOW.plusDays(10),
                NOW.plusDays(20),
                PRODUCER,
                REVIEWER,
                dueAt,
                requirementDeadlineAt,
                ITEMS,
                UUID.randomUUID(),
                null,
                OPERATOR,
                NOW);
    }

    private static DeliverableVersion deliverable(WorkOrder order, int number, UUID key, UUID submittedBy) {
        UUID fileId = UUID.randomUUID();
        return DeliverableVersion.create(
                WORKSPACE,
                order.id(),
                number,
                key,
                "期中案例 v" + number,
                List.of(fileId),
                Map.of(fileId, "a".repeat(64)),
                license(),
                Map.of("CONTENT_CORRECT", "内容已核对", "FORMAT_READABLE", "版式已核对"),
                "提交说明",
                ITEMS,
                submittedBy,
                NOW.plusHours(number));
    }

    private static SourceLicense license() {
        return new SourceLicense(
                "self",
                "教研组",
                "运营团队",
                "自制",
                NOW,
                "REF-1",
                "授权书",
                Set.of("EXTERNAL"),
                Set.of("consultants"),
                Set.of("LOCAL"),
                Set.of("CN"),
                NOW.plusDays(1),
                NOW.plusDays(30));
    }
}
