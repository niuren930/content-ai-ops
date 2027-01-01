package com.contentaiops.platform.interfaces.rest.inbox;

import com.contentaiops.platform.application.inbox.InboxService;
import com.contentaiops.platform.application.pagination.PageRequest;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.application.port.out.inbox.InboxRepository.Filter;
import com.contentaiops.platform.domain.inbox.InboxNotice;
import com.contentaiops.platform.interfaces.rest.common.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/** 只提供当前登录人在当前空间的站内提醒，不接受代查身份。 */
@RestController
@Validated
@RequestMapping("/api/v1/workspaces/{workspaceId}/inbox")
public class InboxController {
    /** 当前会话。 */
    private final CurrentUser user;
    /** 站内提醒用例。 */
    private final InboxService inbox;
    /** 使用统一登录态和工作空间授权。 */
    public InboxController(CurrentUser user, InboxService inbox) {
        this.user = user;
        this.inbox = inbox;
    }
    /** 标为已读的请求。
     * @param keys 列表返回的状态键，每批最多一页
     */
    public record Read(@NotNull @Size(min = 1, max = 100) List<@NotBlank @Size(max = 128) String> keys) {}
    /** 业务标题和个人状态不允许由中间代理缓存。 */
    private static <T> ResponseEntity<ApiResponse<T>> result(T data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(data));
    }
    /** 查询当前仍可见的消息。 */
    @GetMapping
    public ResponseEntity<ApiResponse<PageResponse<InboxNotice>>> list(
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "ALL") Filter filter,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return result(PageResponse.from(
                inbox.list(
                        workspaceId,
                        user.requireId(),
                        filter,
                        new PageRequest(page, size),
                        RequestMetadataFactory.current()),
                notice -> notice));
    }
    /** 未展开时只取本人未读总数。 */
    @GetMapping("/unread")
    public ResponseEntity<ApiResponse<Long>> unread(@PathVariable UUID workspaceId) {
        return result(inbox.unread(workspaceId, user.requireId(), RequestMetadataFactory.current()));
    }
    /** 只更新个人已读状态，不代替任何授权、领取、使用或审核动作。 */
    @PostMapping("/read")
    public ResponseEntity<ApiResponse<Void>> read(@PathVariable UUID workspaceId, @RequestBody @Valid Read body) {
        inbox.markRead(workspaceId, user.requireId(), body.keys(), RequestMetadataFactory.current());
        return result(null);
    }
}
