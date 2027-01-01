package com.contentaiops.platform.application.file;

import com.contentaiops.platform.application.audit.*;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.port.out.asset.MetadataGenerator;
import com.contentaiops.platform.application.port.out.file.*;
import com.contentaiops.platform.application.port.out.file.AnswerSources.Reference;
import com.contentaiops.platform.application.port.out.file.AnswerSources.Source;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.*;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.file.KnowledgeQuestion;
import com.contentaiops.platform.domain.file.SemanticText;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 正式版问答只交付已核实的原文。模型可以选择证据，不能创建资料、给出任意文本或执行写入。 */
@Service
public class KnowledgeService {
    /** 检索和交付都从当前成员资格计算范围。 */
    private final WorkspaceAccessService access;
    /** 复用空间资格锁预留额度。 */
    private final WorkspaceRepository spaces;
    /** 正文来源与运行轨迹。 */
    private final AnswerSources sources;
    /** 本机模型与整理共用连接及超时。 */
    private final MetadataGenerator model;
    /** 向量引擎与选段模型独立配置。 */
    private final EmbeddingModel embeddings;
    /** 只在明确选择混合检索时预留查询额度。 */
    private final SemanticIndex index;
    /** 关闭识别时不使用 OCR 正文。 */
    private final TextIndexPolicy policy;
    /** 不含问题和原文的读取审计。 */
    private final AuditService audit;
    /** 只在额度和最终复核时使用短事务。 */
    private final TransactionTemplate tx;
    /** 当前授权和使用时刻。 */
    private final Clock clock;
    /** 固定依赖不接受模型指定的业务上下文。 */
    public KnowledgeService(
            WorkspaceAccessService access,
            WorkspaceRepository spaces,
            AnswerSources sources,
            MetadataGenerator model,
            EmbeddingModel embeddings,
            SemanticIndex index,
            TextIndexPolicy policy,
            AuditService audit,
            PlatformTransactionManager transactions,
            Clock clock) {
        this.access = access;
        this.spaces = spaces;
        this.sources = sources;
        this.model = model;
        this.embeddings = embeddings;
        this.index = index;
        this.policy = policy;
        this.audit = audit;
        this.clock = clock;
        tx = new TransactionTemplate(transactions);
    }
    /** 每次回答至多带五条原文，不向前端暴露模型连接地址。
     * @param mode MATCH 原文匹配、MODEL 模型选择、FALLBACK 模型不可用、NO_ANSWER 无证据、NO_PERMISSION 未授权模型、QUOTA 本小时额度不足
     * @param retrieval LITERAL 字面查询、HYBRID 已计算混合检索、NOT_READY 本范围没有就绪索引、UNAVAILABLE 向量服务不可用、LIMIT 向量额度不足
     * @param asOf 最后核对时刻
     * @param terms 实际用于查找的字面片段
     * @param citations 可核对的当前正式版引文，模型选中项排首位
     */
    public record Answer(
            String mode, OffsetDateTime asOf, List<String> terms, List<Source> citations, String retrieval) {}
    /** 业务身份只来自受控会话。
     * @param ws 当前空间
     * @param actor 当前账号
     * @param request 追踪标识
     * @param question 本次问题
     * @param source 可选的附件定位范围，所有复核都须保持此限制
     */
    private record Query(UUID ws, UUID actor, RequestMetadata request, KnowledgeQuestion question, Reference source) {}
    /** 查询向量始终只在本次请求内使用。
     * @param status 实际查询方式或回退原因
     * @param vector 归一化查询向量，降级时为空
     */
    private record Retrieval(String status, float[] vector) {}
    /** 查询和交付均重新计算资产、文件及追问范围。 */
    private AnswerSources.Scope scope(Query query, OffsetDateTime now) {
        var context = access.require(query.ws(), query.actor(), WorkspacePermission.ASSET_READ, query.request());
        access.require(query.ws(), query.actor(), WorkspacePermission.FILE_READ, query.request());
        return new AnswerSources.Scope(
                query.ws(),
                query.actor(),
                ContentScope.restrictedActor(context) != null,
                ContentScope.restrictedReader(context, WorkspacePermission.FILE_READ) != null,
                policy.ocr(),
                query.source(),
                now,
                embeddings.settings());
    }
    /** 只有授权范围内存在同代次索引时才发出问题，预留和推理分离。 */
    private Retrieval retrieve(Query query, boolean hybrid) {
        if (!hybrid || query.question().terms().isEmpty()) return new Retrieval("LITERAL", null);
        if (!embeddings.settings().enabled()) return new Retrieval("UNAVAILABLE", null);
        // 先验证本人范围，避免通过锁定不存在的空间泄露身份差异。
        scope(query, OffsetDateTime.now(clock));
        var allowed = tx.execute(status -> {
            spaces.lockQualification(query.ws());
            var scope = scope(query, OffsetDateTime.now(clock));
            if (!sources.available(scope)) return "NOT_READY";
            return index.reserve(query.ws(), query.actor(), scope.settings(), 1) ? "HYBRID" : "LIMIT";
        });
        if (!"HYBRID".equals(allowed)) return new Retrieval(allowed, null);
        try {
            return new Retrieval(allowed, embeddings.question(query.question().question()));
        } catch (RuntimeException unavailable) {
            return new Retrieval("UNAVAILABLE", null);
        }
    }
    /** 每份正式附件只展示一次，两路均命中时展示字面命中位置以便核对。 */
    private List<Source> find(Query query, OffsetDateTime now, Retrieval retrieval) {
        var scope = scope(query, now);
        var question = query.question();
        if (question.terms().isEmpty()) return List.of();
        var literal = sources.find(scope, question.terms(), question.minimumMatches()).stream()
                .filter(item -> question.supports(item.quote()))
                .toList();
        if (retrieval.vector() == null) return literal.stream().limit(5).toList();
        var semantic = sources.similar(scope, retrieval.vector()).stream()
                .filter(item -> question.supportsSemantic(item.quote()))
                .toList();
        var byFile = new LinkedHashMap<Reference, Source>();
        java.util.function.Function<Source, Reference> register = item -> {
            var key = new Reference(item.assetId(), item.versionId(), item.fileId(), item.revision());
            byFile.putIfAbsent(key, item);
            return key;
        };
        var ranked = SemanticText.fuse(
                literal.stream().map(register).toList(),
                semantic.stream().map(register).toList(),
                5);
        return ranked.stream().map(byFile::get).toList();
    }
    /** 默认只按字面查找。传给模型的向量问题和问答选段分别确认和授权。 */
    public Answer ask(
            UUID ws,
            String question,
            boolean useModel,
            boolean hybrid,
            Reference source,
            UUID actor,
            RequestMetadata request) {
        var query = new Query(ws, actor, request, KnowledgeQuestion.parse(question), source);
        var retrieval = retrieve(query, hybrid);
        return answer(query, useModel, retrieval);
    }
    /** 模型选段前后使用同一个查询向量，实时复核授权和候选内容。 */
    private Answer answer(Query query, boolean useModel, Retrieval retrieval) {
        var ws = query.ws();
        var actor = query.actor();
        var request = query.request();
        var now = OffsetDateTime.now(clock);
        var hits = find(query, now, retrieval);
        audit.recordReadSuccess(AuditContext.actor(ws, actor, request), AuditAction.KNOWLEDGE_ASK, "Workspace", ws);
        var terms = query.question().terms();
        if (hits.isEmpty()) return new Answer("NO_ANSWER", now, terms, List.of(), retrieval.status());
        if (!useModel) return new Answer("MATCH", now, terms, hits, retrieval.status());
        var settings = model.settings();
        if (!settings.engine().equals("MODEL")) return new Answer("FALLBACK", now, terms, hits, retrieval.status());
        var id = UUID.randomUUID();
        var candidates = tx.execute(status -> {
            spaces.lockQualification(ws);
            var current = find(query, OffsetDateTime.now(clock), retrieval).stream()
                    .filter(Source::modelAllowed)
                    .toList();
            if (current.isEmpty()) return current;
            if (sources.recent(ws) >= settings.hourlyLimit()) return null;
            sources.begin(
                    ws, actor, id, settings.model(), settings.endpoint(), settings.tokenLimit(), request.traceId());
            return current;
        });
        if (candidates == null || candidates.isEmpty()) {
            var checked = OffsetDateTime.now(clock);
            var refreshed = find(query, checked, retrieval);
            return new Answer(
                    refreshed.isEmpty() ? "NO_ANSWER" : candidates == null ? "QUOTA" : "NO_PERMISSION",
                    checked,
                    terms,
                    refreshed,
                    retrieval.status());
        }
        Integer selected;
        try {
            int choice = model.selectQuote(
                    query.question().question(),
                    candidates.stream().map(Source::quote).toList());
            selected = choice >= 0 && choice <= candidates.size() ? choice : null;
        } catch (RuntimeException failure) {
            selected = null;
        }
        final Integer decision = selected;
        try {
            return tx.execute(status -> {
                spaces.lockQualification(ws);
                var checked = OffsetDateTime.now(clock);
                var current = find(query, checked, retrieval);
                if (!current.stream().filter(Source::modelAllowed).toList().equals(candidates)) {
                    sources.finish(ws, id, "INVALIDATED", candidates, null);
                    return new Answer(
                            current.isEmpty() ? "NO_ANSWER" : "FALLBACK", checked, terms, current, retrieval.status());
                }
                if (decision == null || decision == 0) {
                    sources.finish(ws, id, decision == null ? "FAILED" : "NO_ANSWER", candidates, null);
                    return new Answer(
                            decision == null ? "FALLBACK" : "NO_ANSWER",
                            checked,
                            terms,
                            decision == null ? current : List.of(),
                            retrieval.status());
                }
                var first = candidates.get(decision - 1);
                var ordered = new ArrayList<>(current);
                ordered.remove(first);
                ordered.addFirst(first);
                sources.finish(ws, id, "SELECTED", candidates, decision);
                return new Answer("MODEL", checked, terms, List.copyOf(ordered), retrieval.status());
            });
        } catch (RuntimeException denied) {
            sources.finish(ws, id, "INVALIDATED", candidates, null);
            throw denied;
        }
    }
}
