package com.contentaiops.platform.interfaces.rest.workorder;

import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.application.workorder.WorkOrderApplicationService;
import com.contentaiops.platform.domain.workorder.WorkOrderStatus;
import com.contentaiops.platform.interfaces.rest.common.*;
import com.contentaiops.platform.interfaces.rest.workorder.dto.WorkOrderRequests;
import com.contentaiops.platform.interfaces.rest.workorder.dto.WorkOrderResponses;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/** 制作单、稿件版本、逐项审核和发布 REST 适配器。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/work-orders")
@Validated
public class WorkOrderController {
    private final WorkOrderApplicationService workOrders;
    private final CurrentUser user;

    public WorkOrderController(WorkOrderApplicationService workOrders, CurrentUser user) {
        this.workOrders = workOrders;
        this.user = user;
    }

    @GetMapping
    public ApiResponse<PageResponse<WorkOrderResponses.WorkOrderViewResponse>> list(
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) WorkOrderStatus status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                workOrders.list(
                        workspaceId,
                        status,
                        new PageRequest(page, size),
                        user.requireId(),
                        RequestMetadataFactory.current()),
                WorkOrderResponses.WorkOrderViewResponse::from));
    }

    @GetMapping("/candidates")
    public ApiResponse<PageResponse<WorkOrderResponses.Candidate>> candidates(
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                workOrders.candidates(
                        workspaceId, new PageRequest(page, size), user.requireId(), RequestMetadataFactory.current()),
                WorkOrderResponses.Candidate::from));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<WorkOrderResponses.WorkOrderViewResponse> create(
            @PathVariable UUID workspaceId,
            @RequestHeader("Idempotency-Key") UUID requestKey,
            @Valid @RequestBody WorkOrderRequests.Create body) {
        return view(workOrders.create(
                workspaceId,
                body.gapId(),
                body.requirementRevisionId(),
                body.path(),
                body.title(),
                body.formatSpec(),
                body.quantity(),
                body.assigneeId(),
                body.reviewerId(),
                body.dueAt(),
                body.targetAssetId(),
                requestKey,
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    @GetMapping("/{workOrderId}")
    public ApiResponse<WorkOrderResponses.Detail> detail(
            @PathVariable UUID workspaceId, @PathVariable UUID workOrderId) {
        return ApiResponse.success(WorkOrderResponses.Detail.from(
                workOrders.detail(workspaceId, workOrderId, user.requireId(), RequestMetadataFactory.current())));
    }

    @PostMapping("/{workOrderId}/assign")
    public ApiResponse<WorkOrderResponses.WorkOrderViewResponse> assign(
            @PathVariable UUID workspaceId,
            @PathVariable UUID workOrderId,
            @Valid @RequestBody WorkOrderRequests.Assign body) {
        return view(workOrders.assign(
                workspaceId,
                workOrderId,
                body.lockVersion(),
                body.assigneeId(),
                body.reviewerId(),
                body.dueAt(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    @PostMapping("/{workOrderId}/accept")
    public ApiResponse<WorkOrderResponses.WorkOrderViewResponse> accept(
            @PathVariable UUID workspaceId,
            @PathVariable UUID workOrderId,
            @Valid @RequestBody WorkOrderRequests.LockVersion body) {
        return view(workOrders.accept(
                workspaceId, workOrderId, body.lockVersion(), user.requireId(), RequestMetadataFactory.current()));
    }

    @PostMapping("/{workOrderId}/reject")
    public ApiResponse<WorkOrderResponses.WorkOrderViewResponse> reject(
            @PathVariable UUID workspaceId,
            @PathVariable UUID workOrderId,
            @Valid @RequestBody WorkOrderRequests.Reason body) {
        return view(workOrders.reject(
                workspaceId,
                workOrderId,
                body.lockVersion(),
                body.reason(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    @PostMapping("/{workOrderId}/cancel")
    public ApiResponse<WorkOrderResponses.WorkOrderViewResponse> cancel(
            @PathVariable UUID workspaceId,
            @PathVariable UUID workOrderId,
            @Valid @RequestBody WorkOrderRequests.Reason body) {
        return view(workOrders.cancel(
                workspaceId,
                workOrderId,
                body.lockVersion(),
                body.reason(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    @PostMapping("/{workOrderId}/deliverables")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<WorkOrderResponses.Deliverable> submitDeliverable(
            @PathVariable UUID workspaceId,
            @PathVariable UUID workOrderId,
            @RequestHeader("Idempotency-Key") UUID requestKey,
            @Valid @RequestBody WorkOrderRequests.SubmitDeliverable body) {
        return ApiResponse.success(WorkOrderResponses.Deliverable.from(workOrders.submitDeliverable(
                workspaceId,
                workOrderId,
                requestKey,
                body.lockVersion(),
                body.title(),
                body.fileIds(),
                body.sourceLicense(),
                body.evidence(),
                body.notes(),
                user.requireId(),
                RequestMetadataFactory.current())));
    }

    @PostMapping("/{workOrderId}/deliverables/{deliverableId}/review")
    public ApiResponse<WorkOrderResponses.Review> review(
            @PathVariable UUID workspaceId,
            @PathVariable UUID workOrderId,
            @PathVariable UUID deliverableId,
            @Valid @RequestBody WorkOrderRequests.Review body) {
        return ApiResponse.success(WorkOrderResponses.Review.from(workOrders.review(
                workspaceId,
                workOrderId,
                deliverableId,
                body.lockVersion(),
                body.approved(),
                body.reason(),
                body.checks(),
                user.requireId(),
                RequestMetadataFactory.current())));
    }

    @PostMapping("/{workOrderId}/publish")
    public ApiResponse<WorkOrderResponses.WorkOrderViewResponse> publish(
            @PathVariable UUID workspaceId,
            @PathVariable UUID workOrderId,
            @Valid @RequestBody WorkOrderRequests.LockVersion body) {
        return view(workOrders.publish(
                workspaceId, workOrderId, body.lockVersion(), user.requireId(), RequestMetadataFactory.current()));
    }

    @GetMapping("/{workOrderId}/deliverables/{deliverableId}/files/{fileId}/content")
    public ResponseEntity<InputStreamResource> downloadDeliverableFile(
            @PathVariable UUID workspaceId,
            @PathVariable UUID workOrderId,
            @PathVariable UUID deliverableId,
            @PathVariable UUID fileId) {
        var downloaded = workOrders.downloadDeliverable(
                workspaceId, workOrderId, deliverableId, fileId, user.requireId(), RequestMetadataFactory.current());
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(downloaded.file().mimeType()));
        headers.setContentLength(downloaded.file().sizeBytes());
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(downloaded.file().originalName(), StandardCharsets.UTF_8)
                .build());
        headers.set("X-Content-Type-Options", "nosniff");
        return new ResponseEntity<>(new InputStreamResource(downloaded.content()), headers, HttpStatus.OK);
    }

    private ApiResponse<WorkOrderResponses.WorkOrderViewResponse> view(
            com.contentaiops.platform.application.workorder.WorkOrderView value) {
        return ApiResponse.success(WorkOrderResponses.WorkOrderViewResponse.from(value));
    }
}
