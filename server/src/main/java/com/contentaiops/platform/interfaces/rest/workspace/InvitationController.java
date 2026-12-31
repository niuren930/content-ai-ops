package com.contentaiops.platform.interfaces.rest.workspace;

import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.application.workspace.InvitationService;
import com.contentaiops.platform.domain.workspace.MemberInvitation;
import com.contentaiops.platform.domain.workspace.WorkspaceRole;
import com.contentaiops.platform.interfaces.rest.common.ApiResponse;
import com.contentaiops.platform.interfaces.rest.common.PageResponse;
import com.contentaiops.platform.interfaces.rest.common.RequestMetadataFactory;
import com.contentaiops.platform.interfaces.rest.workspace.dto.WorkspaceMemberResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 站内账号邀请，受邀者不需要预先成为空间成员。 */
@RestController
@RequestMapping("/api/v1/workspaces")
@Validated
public class InvitationController {
    /** 邀请操作端口。 */
    private final InvitationService service;
    /** 当前会话身份。 */
    private final CurrentUser user;

    /** 注入邀请服务和身份端口。 */
    public InvitationController(InvitationService service, CurrentUser user) {
        this.service = service;
        this.user = user;
    }

    /**
     * 签发前由管理端预览，接受时不再接收授权参数。
     * @param username 目标已注册账号的登录名
     * @param roles 拟分配的角色组合，不可授予所有者身份
     * @param audienceGroups 可选受众组，省略时不授予领取范围
     */
    public record Issue(
            @NotBlank @Size(max = 160) String username,
            @NotEmpty @Size(max = 7) Set<@NotBlank String> roles,
            @Size(max = 100) Set<@NotBlank @Size(max = 160) String> audienceGroups) {}

    /**
     * 管理列表和本人收件箱共用的邀请摘要。
     * @param id 本次签发标识，重发后改变
     * @param workspaceId 目标工作空间标识
     * @param workspaceName 用于确认加入的空间名称
     * @param username 受邀账号的登录名
     * @param roles 接受时生效的角色组合
     * @param customRoleNames 仅当前邀请所含的自定义角色显示名称
     * @param audienceGroups 接受时生效的受众组
     * @param issuedAt 本次签发时间，含时区偏移
     * @param expiresAt 失效时间，含时区偏移，到达该时刻后不可接受
     */
    public record View(
            UUID id,
            UUID workspaceId,
            String workspaceName,
            String username,
            List<String> roles,
            java.util.Map<String, String> customRoleNames,
            List<String> audienceGroups,
            OffsetDateTime issuedAt,
            OffsetDateTime expiresAt) {
        /** 隐藏内部签发与收件账号标识。 */
        static View from(MemberInvitation i) {
            return new View(
                    i.id(),
                    i.workspaceId(),
                    i.workspaceName(),
                    i.username(),
                    i.roles().stream().map(WorkspaceRole::name).sorted().toList(),
                    i.roles().stream()
                            .filter(r -> r.definition() != null)
                            .collect(java.util.stream.Collectors.toMap(
                                    WorkspaceRole::name, r -> r.definition().name())),
                    i.audienceGroups().stream().sorted().toList(),
                    i.issuedAt(),
                    i.expiresAt());
        }
    }

    /** 查询本人跨空间的有效邀请。 */
    @GetMapping("/invitations")
    public ApiResponse<PageResponse<View>> inbox(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(
                PageResponse.from(service.inbox(user.requireId(), new PageRequest(page, size)), View::from));
    }

    /** 管理员查询本空间的待处理邀请。 */
    @GetMapping("/{workspaceId}/invitations")
    public ApiResponse<PageResponse<View>> list(
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(PageResponse.from(
                service.list(
                        workspaceId, new PageRequest(page, size), user.requireId(), RequestMetadataFactory.current()),
                View::from));
    }

    /** 签发站内邀请。 */
    @PostMapping("/{workspaceId}/invitations")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<View> issue(@PathVariable UUID workspaceId, @Valid @RequestBody Issue body) {
        return ApiResponse.success(View.from(service.issue(
                workspaceId,
                body.username(),
                body.roles(),
                body.audienceGroups(),
                user.requireId(),
                RequestMetadataFactory.current())));
    }

    /** 重发并使旧邀请立即失效。 */
    @PostMapping("/{workspaceId}/invitations/{invitationId}/reissue")
    public ApiResponse<View> reissue(@PathVariable UUID workspaceId, @PathVariable UUID invitationId) {
        return ApiResponse.success(View.from(
                service.reissue(workspaceId, invitationId, user.requireId(), RequestMetadataFactory.current())));
    }

    /** 管理员撤销邀请。 */
    @DeleteMapping("/{workspaceId}/invitations/{invitationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revoke(@PathVariable UUID workspaceId, @PathVariable UUID invitationId) {
        service.revoke(workspaceId, invitationId, user.requireId(), RequestMetadataFactory.current());
    }

    /** 当前账号接受专属邀请，不允许提交授权参数。 */
    @PostMapping("/{workspaceId}/invitations/{invitationId}/accept")
    public ApiResponse<WorkspaceMemberResponse> accept(
            @PathVariable UUID workspaceId, @PathVariable UUID invitationId) {
        return ApiResponse.success(WorkspaceMemberResponse.from(
                service.accept(workspaceId, invitationId, user.requireId(), RequestMetadataFactory.current())));
    }
}
