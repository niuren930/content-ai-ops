package com.contentaiops.platform.interfaces.rest.feedback;

import com.contentaiops.platform.application.feedback.FeedbackApplicationService;
import com.contentaiops.platform.application.feedback.FeedbackDetail;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.domain.feedback.FeedbackActionType;
import com.contentaiops.platform.domain.feedback.FeedbackStatus;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.PageResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import com.contentaiops.platform.interfaces.rest.feedback.dto.FeedbackRequests;
import com.contentaiops.platform.interfaces.rest.feedback.dto.FeedbackResponses;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 反馈登记、分流、转行动、转需求、关闭、不采纳和重开 REST 适配器。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/feedback")
@Validated
public class FeedbackController {
    private final FeedbackApplicationService feedbacks;
    private final CurrentUser user;

    public FeedbackController(FeedbackApplicationService feedbacks, CurrentUser user) {
        this.feedbacks = feedbacks;
        this.user = user;
    }

    @GetMapping
    public ApiResponse<PageResponse<FeedbackResponses.FeedbackView>> list(
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) FeedbackStatus status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                feedbacks.list(
                        workspaceId,
                        status,
                        new PageRequest(page, size),
                        user.requireId(),
                        RequestMetadataFactory.current()),
                FeedbackResponses.FeedbackView::from));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<FeedbackResponses.Detail> create(
            @PathVariable UUID workspaceId,
            @RequestHeader("Idempotency-Key") UUID requestKey,
            @Valid @RequestBody FeedbackRequests.Create body) {
        return detail(feedbacks.create(
                workspaceId,
                body.assetId(),
                body.versionId(),
                body.releaseId(),
                body.claimId(),
                body.scenario(),
                body.content(),
                requestKey,
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    @GetMapping("/{feedbackId}")
    public ApiResponse<FeedbackResponses.Detail> detail(@PathVariable UUID workspaceId, @PathVariable UUID feedbackId) {
        return detail(feedbacks.detail(workspaceId, feedbackId, user.requireId(), RequestMetadataFactory.current()));
    }

    @PostMapping("/{feedbackId}/triage")
    public ApiResponse<FeedbackResponses.Detail> triage(
            @PathVariable UUID workspaceId,
            @PathVariable UUID feedbackId,
            @Valid @RequestBody FeedbackRequests.Triage body) {
        return detail(feedbacks.triage(
                workspaceId,
                feedbackId,
                body.lockVersion(),
                body.note(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    @PostMapping("/{feedbackId}/actions")
    public ApiResponse<FeedbackResponses.Detail> act(
            @PathVariable UUID workspaceId,
            @PathVariable UUID feedbackId,
            @Valid @RequestBody FeedbackRequests.Act body) {
        return detail(feedbacks.act(
                workspaceId,
                feedbackId,
                body.lockVersion(),
                FeedbackActionType.valueOf(body.actionType()),
                body.summary(),
                body.targetAssetId(),
                body.planId(),
                body.requirementTitle(),
                body.requirementType(),
                body.quantity() == null ? 1 : body.quantity(),
                body.deadlineAt(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    @PostMapping("/{feedbackId}/close")
    public ApiResponse<FeedbackResponses.Detail> close(
            @PathVariable UUID workspaceId,
            @PathVariable UUID feedbackId,
            @Valid @RequestBody FeedbackRequests.Resolution body) {
        return detail(feedbacks.close(
                workspaceId,
                feedbackId,
                body.lockVersion(),
                body.resolution(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    @PostMapping("/{feedbackId}/reject")
    public ApiResponse<FeedbackResponses.Detail> reject(
            @PathVariable UUID workspaceId,
            @PathVariable UUID feedbackId,
            @Valid @RequestBody FeedbackRequests.Reason body) {
        return detail(feedbacks.reject(
                workspaceId,
                feedbackId,
                body.lockVersion(),
                body.reason(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    @PostMapping("/{feedbackId}/reopen")
    public ApiResponse<FeedbackResponses.Detail> reopen(
            @PathVariable UUID workspaceId,
            @PathVariable UUID feedbackId,
            @Valid @RequestBody FeedbackRequests.Reason body) {
        return detail(feedbacks.reopen(
                workspaceId,
                feedbackId,
                body.lockVersion(),
                body.reason(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    private ApiResponse<FeedbackResponses.Detail> detail(FeedbackDetail detail) {
        return ApiResponse.success(FeedbackResponses.Detail.from(detail));
    }
}
