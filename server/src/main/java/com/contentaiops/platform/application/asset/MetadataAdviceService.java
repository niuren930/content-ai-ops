package com.contentaiops.platform.application.asset;

import com.contentaiops.platform.application.audit.*;
import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.application.error.ApplicationExceptions.*;
import com.contentaiops.platform.application.file.TextIndexPolicy;
import com.contentaiops.platform.application.port.out.asset.*;
import com.contentaiops.platform.application.port.out.file.*;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.application.workspace.*;
import com.contentaiops.platform.domain.asset.*;
import com.contentaiops.platform.domain.audit.AuditAction;
import com.contentaiops.platform.domain.workspace.WorkspacePermission;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 受控整理只向配置端点提供一个已获许可的版本附件，推理不占用数据库事务。 */
@Service
public class MetadataAdviceService {
    /** 重新读取成员资格。 */
    private final WorkspaceAccessService access;
    /** 与成员、许可和类型变更共用资格锁。 */
    private final WorkspaceRepository spaces;
    /** 校验资产制作归属。 */
    private final AssetRepository assets;
    /** 来源版本与许可快照。 */
    private final AssetVersionRepository versions;
    /** 校验附件关联与读取范围。 */
    private final AssetFileRepository attachments;
    /** 锁定当前原件以复核扫描状态。 */
    private final ContentFileRepository files;
    /** 本地识别关闭时禁止继续取用识别结果。 */
    private final TextIndexPolicy policy;
    /** 运行证据与额度。 */
    private final MetadataRuns runs;
    /** 受限候选选择器。 */
    private final MetadataGenerator generator;
    /** 短事务只覆盖读取、配额预留与结果确认。 */
    private final TransactionTemplate tx;
    /** 资格检查使用服务器时间。 */
    private final Clock clock;
    /** 成功操作追踪。 */
    private final AuditService audit;

    /** 注入平台已有授权、存储端口与可替换的模型适配器。 */
    public MetadataAdviceService(
            WorkspaceAccessService access,
            WorkspaceRepository spaces,
            AssetRepository assets,
            AssetVersionRepository versions,
            AssetFileRepository attachments,
            ContentFileRepository files,
            TextIndexPolicy policy,
            MetadataRuns runs,
            MetadataGenerator generator,
            PlatformTransactionManager manager,
            Clock clock,
            AuditService audit) {
        this.access = access;
        this.spaces = spaces;
        this.assets = assets;
        this.versions = versions;
        this.attachments = attachments;
        this.files = files;
        this.policy = policy;
        this.runs = runs;
        this.generator = generator;
        this.tx = new TransactionTemplate(manager);
        this.clock = clock;
        this.audit = audit;
    }
    /** 冻结所选版本与请求主体，模型不能指定或重定向这些参数。
     * @param ws 当前空间
     * @param asset 目标资产
     * @param version 来源版本
     * @param file 来源附件
     * @param actor 当前登录账号
     * @param request 本次追踪信息
     */
    private record Target(UUID ws, UUID asset, UUID version, UUID file, UUID actor, RequestMetadata request) {}
    /** 复查时按原文、索引、来源版本及类型目录逐项比较。
     * @param source 只读正文
     * @param origin 持久化所需的来源引用
     * @param input 受限输入
     */
    private record Snapshot(MetadataRuns.Source source, MetadataRuns.Origin origin, MetadataAdvice.Input input) {}
    /** 给当前操作人的一次性建议，不持久化模型原始返回。
     * @param id 运行标识
     * @param versionId 来源版本标识
     * @param fileId 本次唯一来源文件
     * @param engine RULES 本机规则或 MODEL 模型
     * @param model 实际选用的规则版本或模型名
     * @param truncated 是否仅取正文前缀或部分候选句
     * @param advice 经服务端核对的建议及出处
     */
    public record Response(
            UUID id,
            UUID versionId,
            UUID fileId,
            String engine,
            String model,
            boolean truncated,
            MetadataAdvice.Result advice) {}

    /** 在资格锁内核对资产、版本和文件各自的范围，不能借其他版本或同文附件获权。 */
    private Snapshot read(Target target) {
        UUID ws = target.ws(), actor = target.actor(), asset = target.asset(), file = target.file();
        var request = target.request();
        access.require(ws, actor, WorkspacePermission.ASSET_WRITE, request);
        spaces.lockQualification(ws);
        var context = access.require(ws, actor, WorkspacePermission.ASSET_WRITE, request);
        access.require(ws, actor, WorkspacePermission.ASSET_READ, request);
        access.require(ws, actor, WorkspacePermission.FILE_READ, request);
        var current = versions.find(ws, asset, target.version()).orElseThrow(() -> new NotFound("版本不存在"));
        boolean limitedWriter = ContentScope.restrictedWriter(context) != null;
        boolean restrictedVersion = ContentScope.restrictedActor(context) != null
                || ContentScope.restrictedReader(context, WorkspacePermission.FILE_READ) != null;
        if ((limitedWriter && !assets.isOwnedBy(ws, asset, actor))
                || (restrictedVersion && !actor.equals(current.createdBy()) && !actor.equals(current.reviewerId()))
                || !current.content().fileIds().contains(file)) throw new NotFound("版本或附件不可用");
        if (!current.allowsMetadata(file, OffsetDateTime.now(clock)))
            throw new Conflict("整理前需核验有效的 AI 辅助整理许可，已撤回版本不能使用");
        files.lockForUse(ws, file);
        var link = attachments
                .previews(
                        ws,
                        List.of(asset),
                        file,
                        actor,
                        ContentScope.restrictedActor(context) != null,
                        ContentScope.restrictedReader(context, WorkspacePermission.FILE_READ) != null)
                .stream()
                .findFirst()
                .orElseThrow(() -> new NotFound("附件不可用"));
        if ((limitedWriter && !actor.equals(link.createdBy())) || !link.file().isReadyForPublication())
            throw new NotFound("附件不可用");
        var source = runs.source(ws, asset, current.id(), file, policy.ocr(), MetadataAdvice.INPUT_LIMIT);
        if (source == null) throw new Conflict("该附件尚无完整可用的正文，请等待处理或手工填写");
        var origin = new MetadataRuns.Origin(
                current.id(), file, source.revision(), source.indexedAt(), current.lockVersion());
        return new Snapshot(source, origin, MetadataAdvice.prepare(source.body(), spaces.contentTypes(ws)));
    }

    /** 运行前先预留额度，结果交付前复查，超时和撤权不回传模型内容。 */
    public Response suggest(UUID ws, UUID asset, UUID version, UUID file, UUID actor, RequestMetadata request) {
        var target = new Target(ws, asset, version, file, actor, request);
        var settings = generator.settings();
        var id = UUID.randomUUID();
        var snapshot = Objects.requireNonNull(tx.execute(status -> {
            access.require(ws, actor, WorkspacePermission.ASSET_WRITE, request);
            if (settings.engine().equals("OFF")) throw new AdviceUnavailable("本站未启用辅助整理，请手工填写", false);
            var ready = read(target);
            if (runs.recent(ws) >= settings.hourlyLimit())
                throw new AdviceUnavailable("本空间近一小时整理次数已达上限，请稍后再试或手工填写", true);
            var body = ready.source().body();
            runs.begin(
                    ws,
                    id,
                    actor,
                    asset,
                    ready.origin(),
                    settings,
                    body.codePointCount(0, body.length()),
                    request.traceId());
            audit.recordSuccess(
                    AuditContext.actor(ws, actor, request), AuditAction.METADATA_SUGGEST, "MetadataSuggestion", id);
            return ready;
        }));
        try {
            MetadataAdvice.Result result;
            try {
                result = MetadataAdvice.verify(
                        snapshot.input(),
                        generator.generate(snapshot.input()),
                        settings.engine().equals("MODEL"));
            } catch (RuntimeException invalid) {
                throw new AdviceUnavailable("未取得可核验的整理结果，请稍后重试或手工填写", false);
            }
            tx.executeWithoutResult(status -> {
                if (!snapshot.equals(read(target))) throw new Conflict("资料或配置已变更，请重新生成建议");
                runs.success(ws, id, result.evidence());
            });
            boolean partial = snapshot.source().truncated() || snapshot.input().truncated();
            return new Response(id, version, file, settings.engine(), settings.model(), partial, result);
        } catch (RuntimeException error) {
            runs.fail(ws, id);
            throw error;
        }
    }

    /** 仅在版本创建的同一事务中执行，人工修改后仍绑定原始来源，不能将旧建议套用到不相干的文件。 */
    public void adopt(AssetVersion draft, UUID actor, RequestMetadata request) {
        UUID ws = draft.workspaceId(),
                asset = draft.assetId(),
                id = draft.content().suggestionId();
        if (generator.settings().engine().equals("OFF")) throw new Conflict("辅助整理已关闭，请放弃建议后手工填写");
        var origin = runs.origin(ws, id, actor, asset);
        if (origin == null
                || !origin.versionId().equals(draft.previousVersionId())
                || !draft.content().fileIds().contains(origin.fileId())) throw new Conflict("建议已使用或与本次修订不符，请重新核对来源");
        var current = read(new Target(ws, asset, origin.versionId(), origin.fileId(), actor, request));
        if (!origin.equals(current.origin()) || runs.adopt(ws, id, actor, asset, draft.id()) != 1)
            throw new Conflict("建议来源已变化，请重新生成");
        audit.recordSuccess(
                AuditContext.actor(ws, actor, request), AuditAction.METADATA_ADOPT, "MetadataSuggestion", id);
    }
}
