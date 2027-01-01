package com.contentaiops.platform.application.processing;

import com.contentaiops.platform.application.file.TextIndexPolicy;
import com.contentaiops.platform.application.port.out.file.*;
import com.contentaiops.platform.application.port.out.workspace.WorkspaceRepository;
import com.contentaiops.platform.domain.file.SemanticText;
import java.util.ArrayList;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 单实例增量索引。读取授权、预留额度和保存均使用短事务，向量推理不占用连接。 */
@Service
public class SemanticIndexService {
    /** 已有正文及待处理范围。 */
    private final SemanticIndex index;
    /** 当前部署明确开启的本机模型。 */
    private final EmbeddingModel model;
    /** 与正式版资格变更共享空间锁。 */
    private final WorkspaceRepository spaces;
    /** 避免复用已被关闭的识别结果。 */
    private final TextIndexPolicy policy;
    /** 分离推理前后的事务。 */
    private final TransactionTemplate tx;
    /** 无用户指定的空间、文件路径或推理端点。 */
    public SemanticIndexService(
            SemanticIndex index,
            EmbeddingModel model,
            WorkspaceRepository spaces,
            TextIndexPolicy policy,
            PlatformTransactionManager manager) {
        this.index = index;
        this.model = model;
        this.spaces = spaces;
        this.policy = policy;
        tx = new TransactionTemplate(manager);
    }
    /** 资格、文本与进度任一变化，迟到响应必须丢弃。 */
    private boolean current(SemanticIndex.Work work) {
        spaces.lockQualification(work.workspaceId());
        return work.equals(index.next(model.settings(), policy.ocr(), work));
    }
    /** 每轮最多提交一批，失败按原断点退避重试，不跳过失败片段。 */
    public void runBatch() {
        var settings = model.settings();
        if (!settings.enabled()) return;
        index.purge();
        var work = index.next(settings, policy.ocr(), null);
        if (work == null) return;
        var batch = SemanticText.split(work.window(), work.start(), work.total());
        if (!Boolean.TRUE.equals(tx.execute(status -> {
            if (!current(work)
                    || !index.reserve(
                            work.workspaceId(), null, settings, batch.chunks().size())) return false;
            index.prepare(work, settings.profile());
            return true;
        }))) return;
        var vectors = new ArrayList<SemanticIndex.Vector>();
        try {
            var result = model.encode(
                    batch.chunks().stream().map(SemanticText.Chunk::text).toList());
            for (int i = 0; i < batch.chunks().size(); i++)
                vectors.add(new SemanticIndex.Vector(batch.chunks().get(i).start(), result.get(i)));
        } catch (RuntimeException failure) {
            tx.executeWithoutResult(status -> {
                if (current(work)) index.fail(work);
            });
            return;
        }
        tx.executeWithoutResult(status -> {
            if (current(work)) index.store(work, vectors, batch.next(), batch.ready());
        });
    }
}
