package com.contentaiops.platform.interfaces.rest.planning;

import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.planning.PlanningApplicationService;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.domain.planning.PreparationPlan;
import com.contentaiops.platform.interfaces.rest.common.*;
import com.contentaiops.platform.interfaces.rest.planning.dto.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/** 计划、需求、覆盖批次和缺口 REST 适配器。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/plans")
@Validated
public class PlanningController {
    private final PlanningApplicationService planning;
    private final CurrentUser user;

    /** 注入计划应用服务与当前用户解析器。 */
    public PlanningController(PlanningApplicationService planning, CurrentUser user) {
        this.planning = planning;
        this.user = user;
    }

    /** 分页查询当前工作空间的准备计划。 */
    @GetMapping
    public ApiResponse<PageResponse<PlanningResponses.Plan>> list(
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                planning.listPlans(
                        workspaceId, new PageRequest(page, size), user.requireId(), RequestMetadataFactory.current()),
                PlanningResponses.Plan::from));
    }

    /** 使用请求头 Idempotency-Key 幂等创建准备计划。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<PlanningResponses.Plan> create(
            @PathVariable UUID workspaceId,
            @RequestHeader("Idempotency-Key") UUID requestKey,
            @Valid @RequestBody PlanningRequests.CreatePlan body) {
        return result(planning.createPlan(
                workspaceId,
                requestKey,
                body.title(),
                body.purpose(),
                body.audience(),
                body.channel(),
                body.region(),
                body.timezone(),
                body.useFrom(),
                body.useUntil(),
                body.preparationDeadline(),
                body.ownerId(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    /** 查询单个准备计划详情。 */
    @GetMapping("/{planId}")
    public ApiResponse<PlanningResponses.Plan> get(@PathVariable UUID workspaceId, @PathVariable UUID planId) {
        return result(planning.getPlan(workspaceId, planId, user.requireId(), RequestMetadataFactory.current()));
    }

    /** 更新计划配置并生成新修订，需携带乐观锁版本。 */
    @PatchMapping("/{planId}")
    public ApiResponse<PlanningResponses.Plan> update(
            @PathVariable UUID workspaceId,
            @PathVariable UUID planId,
            @Valid @RequestBody PlanningRequests.UpdatePlan body) {
        return result(planning.updatePlan(
                workspaceId,
                planId,
                body.lockVersion(),
                body.title(),
                body.purpose(),
                body.audience(),
                body.channel(),
                body.region(),
                body.timezone(),
                body.useFrom(),
                body.useUntil(),
                body.preparationDeadline(),
                body.ownerId(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    /** 按乐观锁版本启用计划。 */
    @PostMapping("/{planId}/activate")
    public ApiResponse<PlanningResponses.Plan> activate(
            @PathVariable UUID workspaceId,
            @PathVariable UUID planId,
            @Valid @RequestBody PlanningRequests.LockVersion body) {
        return result(planning.activatePlan(
                workspaceId, planId, body.lockVersion(), user.requireId(), RequestMetadataFactory.current()));
    }

    /** 分页查询计划下的需求当前快照。 */
    @GetMapping("/{planId}/requirements")
    public ApiResponse<PageResponse<PlanningResponses.Requirement>> requirements(
            @PathVariable UUID workspaceId,
            @PathVariable UUID planId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                planning.listRequirements(
                        workspaceId,
                        planId,
                        new PageRequest(page, size),
                        user.requireId(),
                        RequestMetadataFactory.current()),
                PlanningResponses.Requirement::from));
    }

    /** 为计划新增需求并返回需求与首版修订快照。 */
    @PostMapping("/{planId}/requirements")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<PlanningResponses.Requirement> createRequirement(
            @PathVariable UUID workspaceId,
            @PathVariable UUID planId,
            @Valid @RequestBody PlanningRequests.CreateRequirement body) {
        return requirement(planning.createRequirement(
                workspaceId,
                planId,
                body.stableKey(),
                body.title(),
                body.typeCode(),
                body.quantity(),
                body.required(),
                body.deadlineAt(),
                body.acceptanceItems(),
                body.changeReason(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    /** 修订需求配置与状态并追加不可变修订。 */
    @PatchMapping("/{planId}/requirements/{requirementId}")
    public ApiResponse<PlanningResponses.Requirement> updateRequirement(
            @PathVariable UUID workspaceId,
            @PathVariable UUID planId,
            @PathVariable UUID requirementId,
            @Valid @RequestBody PlanningRequests.UpdateRequirement body) {
        return requirement(planning.updateRequirement(
                workspaceId,
                planId,
                requirementId,
                body.lockVersion(),
                body.status(),
                body.title(),
                body.typeCode(),
                body.quantity(),
                body.required(),
                body.deadlineAt(),
                body.acceptanceItems(),
                body.changeReason(),
                user.requireId(),
                RequestMetadataFactory.current()));
    }

    /** 查询计划最近一次覆盖批次、需求结果行与持续缺口。 */
    @GetMapping("/{planId}/coverage")
    public ApiResponse<PlanningResponses.CoverageView> coverage(
            @PathVariable UUID workspaceId, @PathVariable UUID planId) {
        return ApiResponse.success(PlanningResponses.CoverageView.from(
                planning.latestCoverage(workspaceId, planId, user.requireId(), RequestMetadataFactory.current())));
    }

    /** 使用 Idempotency-Key 幂等触发覆盖重算并返回最新覆盖视图。 */
    @PostMapping("/{planId}/coverage/recalculate")
    public ApiResponse<PlanningResponses.CoverageView> recalculate(
            @PathVariable UUID workspaceId,
            @PathVariable UUID planId,
            @RequestHeader("Idempotency-Key") UUID requestKey) {
        return ApiResponse.success(PlanningResponses.CoverageView.from(planning.recalculate(
                workspaceId, planId, requestKey, user.requireId(), RequestMetadataFactory.current())));
    }

    /** 分页查询计划的覆盖批次历史。 */
    @GetMapping("/{planId}/coverage/runs")
    public ApiResponse<PageResponse<PlanningResponses.CoverageRun>> runs(
            @PathVariable UUID workspaceId,
            @PathVariable UUID planId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                planning.listRuns(
                        workspaceId,
                        planId,
                        new PageRequest(page, size),
                        user.requireId(),
                        RequestMetadataFactory.current()),
                PlanningResponses.CoverageRun::from));
    }

    /** 分页查询计划的持续缺口列表。 */
    @GetMapping("/{planId}/gaps")
    public ApiResponse<PageResponse<PlanningResponses.Gap>> gaps(
            @PathVariable UUID workspaceId,
            @PathVariable UUID planId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                planning.listGaps(
                        workspaceId,
                        planId,
                        new PageRequest(page, size),
                        user.requireId(),
                        RequestMetadataFactory.current()),
                PlanningResponses.Gap::from));
    }

    /** 将计划领域对象包装为成功响应。 */
    private ApiResponse<PlanningResponses.Plan> result(PreparationPlan plan) {
        return ApiResponse.success(PlanningResponses.Plan.from(plan));
    }

    /** 将需求快照包装为成功响应。 */
    private ApiResponse<PlanningResponses.Requirement> requirement(
            com.contentaiops.platform.domain.planning.RequirementSnapshot snapshot) {
        return ApiResponse.success(PlanningResponses.Requirement.from(snapshot));
    }
}
