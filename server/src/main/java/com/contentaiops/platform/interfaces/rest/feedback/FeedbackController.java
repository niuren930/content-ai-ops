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
import java.time.LocalDate;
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

    /** 创建反馈接口适配器并注入反馈用例与当前用户端口。 */
    public FeedbackController(FeedbackApplicationService feedbacks, CurrentUser user) {
        this.feedbacks = feedbacks;
        this.user = user;
    }

    /** 分页查询反馈列表，可按反馈状态过滤。 */
    @GetMapping
    public ApiResponse<PageResponse<FeedbackResponses.FeedbackView>> list(
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) FeedbackStatus status,
            @RequestParam(defaultValue = "false") boolean pending,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) String scenario,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) LocalDate start,
            @RequestParam(required = false) LocalDate end,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                feedbacks.list(
                        workspaceId,
                        new FeedbackApplicationService.Query(status, pending, source, scenario, keyword, start, end),
                        new PageRequest(page, size),
                        user.requireId(),
                        RequestMetadataFactory.current()),
                FeedbackResponses.FeedbackView::from));
    }

    /** 按当前读取权限汇总登记趋势、状态和高频场景。 */
    @GetMapping("/report")
    public ApiResponse<FeedbackResponses.Report> report(
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "30") int period,
            @RequestParam(required = false) String source) {
        return ApiResponse.success(FeedbackResponses.Report.from(
                feedbacks.report(workspaceId, period, source, user.requireId(), RequestMetadataFactory.current())));
    }

    /** 登记反馈，要求通过 Idempotency-Key 请求头提供幂等键并返回完整反馈详情。 */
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

    /** 查询单条反馈详情，包含处置行动与处理时间线。 */
    @GetMapping("/{feedbackId}")
    public ApiResponse<FeedbackResponses.Detail> detail(@PathVariable UUID workspaceId, @PathVariable UUID feedbackId) {
        return detail(feedbacks.detail(workspaceId, feedbackId, user.requireId(), RequestMetadataFactory.current()));
    }

    /** 对反馈执行分流处理并记录备注。 */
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

    /** 登记反馈处置行动（转修订、转下一轮需求或不处理）。 */
    @PostMapping("/{feedbackId}/actions")
    public ApiResponse<FeedbackResponses.Detail> act(
            @PathVariable UUID workspaceId,
            @PathVariable UUID feedbackId,
            @Valid @RequestBody FeedbackRequests.Act body) {
        // 将请求中的行动类型字符串转换为枚举，未传数量时默认 1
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
                body.matchFields(),
                body.quantity() == null ? 1 : body.quantity(),
                body.deadlineAt(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    /** 关闭反馈并记录解决结果。 */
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

    /** 不采纳反馈并记录原因。 */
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

    /** 重新打开已关闭或不采纳的反馈并记录原因。 */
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

    /** 将应用层反馈详情包装为统一成功响应。 */
    private ApiResponse<FeedbackResponses.Detail> detail(FeedbackDetail detail) {
        return ApiResponse.success(FeedbackResponses.Detail.from(detail));
    }
}
