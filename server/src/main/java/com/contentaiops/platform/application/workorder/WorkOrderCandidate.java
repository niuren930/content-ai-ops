package com.contentaiops.platform.application.workorder;

import java.util.UUID;

/** 可分派成员及其制作、审核能力。 */
public record WorkOrderCandidate(
        UUID userId, String username, String displayName, boolean canProduce, boolean canReview) {}
