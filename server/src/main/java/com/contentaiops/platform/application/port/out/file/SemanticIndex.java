package com.contentaiops.platform.application.port.out.file;

import java.time.OffsetDateTime;
import java.util.*;

/** 后台语义索引所需的受控窗口与额度，只保存向量和定位。 */
public interface SemanticIndex {
    /** 单个待处理的正文窗口。后台按全部空间轮询，单次读写必须绑定这组来源。
     * @param workspaceId 所属空间
     * @param versionId 当前正式版
     * @param fileId 版本附件
     * @param revision 存储修订
     * @param indexedAt 正文提取时刻
     * @param start 本次首片起点，从一开始
     * @param total 完整规范化正文的码点数
     * @param window 仅包含当批所需的规范化正文
     */
    record Work(
            UUID workspaceId,
            UUID versionId,
            UUID fileId,
            int revision,
            OffsetDateTime indexedAt,
            int start,
            int total,
            String window) {}
    /** 单个受保护向量。
     * @param start 正文中的起始字符位置，从一开始
     * @param values 单位向量
     */
    record Vector(int start, float[] values) {}
    /** 选取有专项许可且本小时仍可处理的待索引正文，传入任务时精确复核当前进度。 */
    Work next(EmbeddingModel.Settings settings, boolean ocr, Work work);
    /** 在空间资格锁内预留请求，后台与用户各自计量。 */
    boolean reserve(UUID workspaceId, UUID actorId, EmbeddingModel.Settings settings, int inputs);
    /** 创建或切换代次，同代次从上次进度继续。 */
    void prepare(Work work, String profile);
    /** 提交片段和进度由应用层事务保障原子性。 */
    void store(Work work, List<Vector> vectors, int next, boolean ready);
    /** 失败保留完整批次和断点，退避后自动重试。 */
    void fail(Work work);
    /** 分批清理到期或失去核验资格的向量。 */
    void purge();
}
