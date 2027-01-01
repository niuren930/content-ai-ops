package com.contentaiops.platform.interfaces.rest.report;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.pagination.*;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.application.port.out.report.ReportRepository.*;
import com.contentaiops.platform.application.report.*;
import com.contentaiops.platform.application.report.ReportService.*;
import com.contentaiops.platform.domain.insights.ReportJob;
import com.contentaiops.platform.domain.insights.ReportJob.*;
import com.contentaiops.platform.domain.insights.ReportSnapshot.Parameters;
import com.contentaiops.platform.interfaces.rest.common.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/** 报告中心与问答共用的接口。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}")
public class ReportController {
    /** 登录主体。 */
    private final CurrentUser user;
    /** 预览生成及导出。 */
    private final ReportService reports;
    /** 分享和反馈。 */
    private final ReportSharing sharing;
    /** 注入报告中心与问答共用的接口所需依赖。 */
    public ReportController(CurrentUser user, ReportService reports, ReportSharing sharing) {
        this.user = user;
        this.reports = reports;
        this.sharing = sharing;
    }
    /** 预览条件。
     * @param reportId 重跑目标，首次创建为空
     * @param parameters 冻结条件
     */
    public record Preview(UUID reportId, @NotNull Parameters parameters) {}
    /** 本人一次性确认。
     * @param token 预览返回的版本标识
     */
    public record Confirmation(@NotNull UUID token) {}
    /** 指定格式。
     * @param format 仅允许三种导出格式
     */
    public record FileRequest(@NotNull Kind format) {}
    /** 定向授权。
     * @param username 接收人账号
     * @param expiresAt 明确截止时刻
     */
    public record ShareRequest(@NotBlank @Size(max = 128) String username, @NotNull OffsetDateTime expiresAt) {}
    /** 版本问题。
     * @param feedback 反馈或处理标记
     */
    public record FeedbackRequest(@NotNull Feedback feedback) {}
    /** 全部版本与作业响应禁止缓存。 */
    private <T> ResponseEntity<ApiResponse<T>> ok(T data) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(data));
    }
    /** 只使用会话主体和本次请求链路。 */
    private AuditContext context(UUID ws) {
        return AuditContext.actor(ws, user.requireId(), RequestMetadataFactory.current());
    }
    /** 查询可用报告模板。仅返回当前角色具备业务范围读取权限的模板和附加能力。 */
    @GetMapping("/report-templates")
    public ResponseEntity<ApiResponse<List<Option>>> templates(@PathVariable UUID workspaceId) {
        var c = context(workspaceId);
        return ok(reports.templates(c));
    }
    /** 预览报告。冻结当前可读数据并签发十分钟内有效的本人确认令牌。重新生成须携带原报告标识。 */
    @PostMapping("/reports/preview")
    public ResponseEntity<ApiResponse<View>> preview(@PathVariable UUID workspaceId, @Valid @RequestBody Preview body) {
        var c = context(workspaceId);
        return ok(reports.preview(c, body.reportId(), body.parameters()));
    }
    /** 确认生成报告。创建第一版并异步校验冻结范围。确认令牌只生效一次，同键同参重放返回原作业。 */
    @PostMapping("/reports")
    public ResponseEntity<ApiResponse<ReportJob>> generate(
            @PathVariable UUID workspaceId,
            @Valid @RequestBody Confirmation body,
            @RequestHeader("Idempotency-Key") UUID key) {
        var c = context(workspaceId);
        return ok(reports.submit(c, null, body.token(), key));
    }
    /** 查询我的报告。仅列出本人报告的最新确认版本和作业状态，不返回业务内容。 */
    @GetMapping("/reports")
    public ResponseEntity<ApiResponse<PageResult<Entry>>> directory(
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        var c = context(workspaceId);
        return ok(reports.list(c, null, new PageRequest(page, size)));
    }
    /** 查询报告最新状态。读取本人报告最新确认版本的生成进度，包括失败作业。 */
    @GetMapping("/reports/{id}")
    public ResponseEntity<ApiResponse<Entry>> latest(@PathVariable UUID workspaceId, @PathVariable UUID id) {
        var c = context(workspaceId);
        return ok(reports.latest(c, id));
    }
    /** 确认生成新版。只接受本人为该报告新建的预览。同键重放不增加版本。 */
    @PostMapping("/reports/{id}/regenerate")
    public ResponseEntity<ApiResponse<ReportJob>> regenerate(
            @PathVariable UUID workspaceId,
            @PathVariable UUID id,
            @Valid @RequestBody Confirmation body,
            @RequestHeader("Idempotency-Key") UUID key) {
        var c = context(workspaceId);
        return ok(reports.submit(c, id, body.token(), key));
    }
    /** 查询报告历史。按确认时间倒序列出本人的版本与对应生成作业。 */
    @GetMapping("/reports/{id}/versions")
    public ResponseEntity<ApiResponse<PageResult<Entry>>> versions(
            @PathVariable UUID workspaceId,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        var c = context(workspaceId);
        return ok(reports.list(c, id, new PageRequest(page, size)));
    }
    /** 读取指定报告版本。复核原始授权范围后返回冻结内容，当前失效提示单独展示。 */
    @GetMapping("/report-versions/{id}")
    public ResponseEntity<ApiResponse<View>> version(@PathVariable UUID workspaceId, @PathVariable UUID id) {
        var c = context(workspaceId);
        return ok(reports.read(c, id));
    }
    /** 申请导出报告。仅创建者具备 EXPORT_DATA 和当前原数据权限时可以导出成功版本。 */
    @PostMapping("/report-versions/{id}/exports")
    public ResponseEntity<ApiResponse<ReportJob>> export(
            @PathVariable UUID workspaceId,
            @PathVariable UUID id,
            @Valid @RequestBody FileRequest body,
            @RequestHeader("Idempotency-Key") UUID key) {
        var c = context(workspaceId);
        return ok(reports.export(c, id, body.format(), key));
    }
    /** 查询报告作业。仅限当前账号的生成与导出作业，失败时可核实权限后重试。 */
    @GetMapping("/jobs/{id}")
    public ResponseEntity<ApiResponse<ReportJob>> job(@PathVariable UUID workspaceId, @PathVariable UUID id) {
        var c = context(workspaceId);
        return ok(reports.job(c, id));
    }
    /** 重试报告作业。仅对本人失败作业重新排队，沿用版本、数据及导出格式。 */
    @PostMapping("/jobs/{id}/retry")
    public ResponseEntity<ApiResponse<ReportJob>> retry(@PathVariable UUID workspaceId, @PathVariable UUID id) {
        var c = context(workspaceId);
        return ok(reports.retry(c, id));
    }
    /** 定向分享报告。创建者须有导出许可。接收人必须有完整业务范围，授权不会延伸到新版本。 */
    @PostMapping("/report-versions/{id}/shares")
    public ResponseEntity<ApiResponse<Share>> share(
            @PathVariable UUID workspaceId,
            @PathVariable UUID id,
            @Valid @RequestBody ShareRequest body,
            @RequestHeader("Idempotency-Key") UUID key) {
        var c = context(workspaceId);
        return ok(sharing.send(c, id, body.username(), body.expiresAt(), key));
    }
    /** 查询版本分享记录。创建者可核对接收人、失效时间、撤销和反馈状态。 */
    @GetMapping("/report-versions/{id}/shares")
    public ResponseEntity<ApiResponse<PageResult<Share>>> outgoing(
            @PathVariable UUID workspaceId,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        var c = context(workspaceId);
        return ok(sharing.list(c, id, new PageRequest(page, size)));
    }
    /** 查询收到的报告。只返回本人未到期且未撤销的分享索引，打开时重新鉴权。 */
    @GetMapping("/report-shares")
    public ResponseEntity<ApiResponse<PageResult<Share>>> incoming(
            @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        var c = context(workspaceId);
        return ok(sharing.list(c, null, new PageRequest(page, size)));
    }
    /** 打开指定分享。仅指定接收账号可查看，创建人或收件人失去原始范围时整份拒绝。 */
    @GetMapping("/report-shares/{id}")
    public ResponseEntity<ApiResponse<View>> shared(@PathVariable UUID workspaceId, @PathVariable UUID id) {
        var c = context(workspaceId);
        return ok(sharing.open(c, id));
    }
    /** 撤销报告分享。仅创建者可撤销。已下载到平台外的副本无法收回。 */
    @DeleteMapping("/report-shares/{id}")
    public ResponseEntity<ApiResponse<UUID>> revoke(@PathVariable UUID workspaceId, @PathVariable UUID id) {
        var c = context(workspaceId);
        return ok(sharing.revoke(c, id));
    }
    /** 处理报告反馈。有效期内接收人可反馈，创建者可将待核对问题标记为已处理。 */
    @PostMapping("/report-shares/{id}/feedback")
    public ResponseEntity<ApiResponse<Share>> feedback(
            @PathVariable UUID workspaceId, @PathVariable UUID id, @Valid @RequestBody FeedbackRequest body) {
        var c = context(workspaceId);
        return ok(sharing.feedback(c, id, body.feedback()));
    }
    /** 文件以附件方式下载，禁止内联嗅探和复用缓存。 */
    @GetMapping("/exports/{id}/content")
    public ResponseEntity<byte[]> content(@PathVariable UUID workspaceId, @PathVariable UUID id) {
        var file = reports.download(context(workspaceId), id);
        var extension =
                switch (file.kind()) {
                    case HTML -> "html";
                    case CSV -> "csv";
                    case MARKDOWN -> "md";
                    default -> throw new IllegalStateException();
                };
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=report-" + id + "." + extension)
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .body(file.bytes());
    }
}
