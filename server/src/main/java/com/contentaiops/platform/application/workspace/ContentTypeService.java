package com.contentaiops.platform.application.workspace;

import com.contentaiops.platform.application.audit.AuditContext;
import com.contentaiops.platform.application.audit.AuditService;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.port.out.extension.IndustryRules;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.domain.asset.ContentTypeRule;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 空间资料类型管理，配置只影响后续登记与需求修订，不授予内容权限。 */
@Service
public class ContentTypeService {
    /** 空间配置持久化和资格变更锁。 */
    private final WorkspaceRepository repository;
    /** 当前空间的成员授权。 */
    private final WorkspaceAccessService access;
    /** 与更新同事务保存变更记录。 */
    private final AuditService audit;

    /** 已装配模块保留其字段类型编码。 */
    private final IndustryRules rules;
    /** 仅依赖空间用例和行业目录端口。 */
    public ContentTypeService(
            WorkspaceRepository repository, WorkspaceAccessService access, AuditService audit, IndustryRules rules) {
        this.rules = rules;
        this.repository = repository;
        this.access = access;
        this.audit = audit;
    }

    /** 按工作空间读取表单配置，不返回实例数据、成员信息或历史内容。 */
    @Transactional(readOnly = true)
    public List<ContentTypeRule> list(UUID ws, UUID actor, RequestMetadata request) {
        access.requireMembership(ws, actor, request);
        return repository.contentTypes(ws);
    }

    /** 首次保存指定修订号 0，后续必须匹配已读取的修订号。 */
    @Transactional
    public ContentTypeRule save(
            UUID ws,
            String code,
            String name,
            int expected,
            boolean enabled,
            List<ContentTypeRule.Field> fields,
            List<ContentTypeRule.Check> checks,
            UUID actor,
            RequestMetadata request) {
        access.require(ws, actor, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        repository.lockQualification(ws);
        access.require(ws, actor, WorkspacePermission.WORKSPACE_MANAGE_MEMBERS, request);
        var current = repository.contentType(ws, code);
        if ((current.isPresent() && current.get().industry() != null)
                || (current.isEmpty()
                        && rules.installed().stream()
                                .anyMatch(m ->
                                        m.qualityRule() != null && m.types().contains(code))))
            throw new ApplicationExceptions.Conflict("该类型由行业模块维护，请在行业能力中调整版本");
        if (current.map(ContentTypeRule::revision).orElse(0) != expected)
            throw new ApplicationExceptions.Conflict("资料类型已被修改，请刷新后核对配置");
        var rule = new ContentTypeRule(code, name, expected + 1, enabled, fields, checks);
        repository.appendContentType(ws, rule, actor);
        audit.recordSuccess(AuditContext.actor(ws, actor, request), AuditAction.CONTENT_TYPE_SAVE, "ContentType", ws);
        return rule;
    }
}
