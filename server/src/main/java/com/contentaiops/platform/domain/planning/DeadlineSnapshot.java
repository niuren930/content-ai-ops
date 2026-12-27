package com.contentaiops.platform.domain.planning;

import java.time.OffsetDateTime;
import java.util.UUID;

/** 不可变的按期履约证据；UNVERIFIED 的数量为空，禁止将后补就绪数冒充截止结果。 */
public record DeadlineSnapshot(
        UUID requirementId,
        UUID requirementRevisionId,
        String stableKey,
        int requiredQuantity,
        OffsetDateTime deadlineAt,
        boolean afterBaseline,
        String status,
        Integer readyQuantity,
        UUID evidenceRunId,
        OffsetDateTime frozenAt) {}
