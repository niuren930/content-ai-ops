package com.contentaiops.platform.application.port.out.file;

import java.time.OffsetDateTime;
import java.util.*;

/** 按精确的当前正式版和附件查询问答证据，不依赖标题或同文副本推断权限。 */
public interface AnswerSources {
    /** 受控引文不包含内部对象键或完整正文。
     * @param assetId 资产标识
     * @param versionId 当前正式版标识
     * @param versionNumber 正式版号
     * @param title 版本冻结标题
     * @param fileId 文件标识
     * @param fileName 原件名称
     * @param revision 存储修订号
     * @param indexedAt 文字提取时间
     * @param start 原文片段在规范化正文中的首字符位置，从 1 开始
     * @param quote 受限原文片段
     * @param ocrPage 扫描件命中页，普通文字层为空
     * @param ocrConfidence 命中页的词置信度均值
     * @param modelAllowed 是否额外核验了 AI_QA 专项用途且索引完整
     * @param partial 是否仅提取了部分文件
     */
    record Source(
            UUID assetId,
            UUID versionId,
            int versionNumber,
            String title,
            UUID fileId,
            String fileName,
            int revision,
            OffsetDateTime indexedAt,
            int start,
            String quote,
            Integer ocrPage,
            Integer ocrConfidence,
            boolean modelAllowed,
            boolean partial) {
        /** 仅以 Unicode 码点数写入运行记录，避免将引文绑定到更新语句。 */
        public int quoteLength() {
            return quote.codePointCount(0, quote.length());
        }
    }
    /** 追问只传定位信息，不能作为可见性或许可证明。
     * @param assetId 原资产标识
     * @param versionId 用户选择的正式版标识
     * @param fileId 该版引用的文件标识
     * @param revision 原件存储修订号，从一开始
     */
    record Reference(UUID assetId, UUID versionId, UUID fileId, int revision) {
        /** 不完整的条件不得自动退回全空间检索。 */
        public Reference {
            if (assetId == null || versionId == null || fileId == null || revision < 1)
                throw new IllegalArgumentException("请提供完整的追问来源");
        }
    }
    /** 两路候选共用的读取范围，模型不能改变其中任一字段。
     * @param workspaceId 本次工作空间
     * @param actorId 已登录账号
     * @param restrictedAssets 是否限制到本人制作或审核的资产
     * @param restrictedFiles 是否限制到本人制作或审核的文件
     * @param ocr 是否允许识别文字
     * @param source 追问限定的原始来源
     * @param now 本次核验时刻
     * @param settings 固定索引代次和相似度下限
     */
    record Scope(
            UUID workspaceId,
            UUID actorId,
            boolean restrictedAssets,
            boolean restrictedFiles,
            boolean ocr,
            Reference source,
            OffsetDateTime now,
            EmbeddingModel.Settings settings) {}
    /** 在本人可见范围内取前二十条供属性复核，所有检索词按字面绑定。 */
    List<Source> find(Scope scope, List<String> terms, int minimum);
    /** 在处理问题前确认有该用户可用的向量，禁止通过历史坐标触发无权查询。 */
    boolean available(Scope scope);
    /** 授权后精确计算同代次片段的相似度，按降序返回候选。 */
    List<Source> similar(Scope scope, float[] vector);
    /** 最近一小时本空间的模型请求数，含失败和未返回请求。 */
    long recent(UUID ws);
    /** 模型执行前预留额度，禁止保存问题、片段及客户端提供的身份。 */
    void begin(UUID ws, UUID actor, UUID id, String model, String endpoint, int tokenLimit, String trace);
    /** 保存候选的身份和位置及最终选择，失败或结果失效时不保留正文。 */
    void finish(UUID ws, UUID id, String status, List<Source> candidates, Integer selected);
}
