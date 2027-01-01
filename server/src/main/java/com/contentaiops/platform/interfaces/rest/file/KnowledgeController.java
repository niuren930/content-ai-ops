package com.contentaiops.platform.interfaces.rest.file;

import com.contentaiops.platform.application.file.KnowledgeService;
import com.contentaiops.platform.application.port.in.CurrentUser;
import com.contentaiops.platform.application.port.out.file.AnswerSources.Reference;
import com.contentaiops.platform.interfaces.rest.common.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/** 问题只在请求体中传送，禁止存入浏览器和代理缓存。 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/library")
public class KnowledgeController {
    /** 会话主体。 */
    private final CurrentUser user;
    /** 正式版问答服务。 */
    private final KnowledgeService service;
    /** 仅委派给已授权的应用入口。 */
    public KnowledgeController(CurrentUser user, KnowledgeService service) {
        this.user = user;
        this.service = service;
    }
    /** 每次独立请求不继承旧授权或结果。
     * @param question 提问原文，规范化后最多 128 个字符
     * @param useModel 是否明确请求本机模型选择引文，默认关闭
     * @param hybrid 是否明确请求本机向量与字面混合检索，默认关闭
     * @param source 追问时限定单份正式版附件，省略时按本人可读范围检索
     */
    public record Ask(@NotBlank @Size(max = 256) String question, boolean useModel, boolean hybrid, Reference source) {}
    /** 模型不可用时仍能查看当前有权读取的匹配原句。 */
    @PostMapping("/answers")
    public ResponseEntity<ApiResponse<KnowledgeService.Answer>> ask(
            @PathVariable UUID workspaceId, @Valid @RequestBody Ask body) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(service.ask(
                        workspaceId,
                        body.question(),
                        body.useModel(),
                        body.hybrid(),
                        body.source(),
                        user.requireId(),
                        RequestMetadataFactory.current())));
    }
}
