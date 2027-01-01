package com.contentaiops.platform.application.port.out.file;

import com.contentaiops.platform.domain.file.AssetFile;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 资产文件关联持久化端口。
 *
 * <p>查询始终同时限定 workspaceId 与 assetId，避免通过文件或资产 ID 跨租户访问。
 */
public interface AssetFileRepository {
    /** 可见附件中的首处命中，按资产与文件关联去重。
     * @param file 重新授权的附件
     * @param assetTitle 所属内容标题
     * @param before 命中前的有限上下文
     * @param matched 保留原文大小写的匹配片段
     * @param after 命中后的有限上下文
     * @param partial 是否有未提取的内容
     * @param currentVersion 可读的当前正式版编号，未匹配或无权核实时为空
     * @param ocrPage 扫描文字首处命中的原件页码，普通文档为空
     * @param ocrConfidence 命中页的词置信度均值，范围 0 至 100
     */
    record TextHit(
            AssetFile file,
            String assetTitle,
            String before,
            String matched,
            String after,
            boolean partial,
            Integer currentVersion,
            Integer ocrPage,
            Integer ocrConfidence) {}
    /** 只统计本人可预览的受支持附件关联。
     * @param searchable 已提取且有可检索文字的数量
     * @param partial 可检索但存在截断的数量
     * @param pending 等待处理或重试的数量
     * @param empty 未识别出文字的数量
     * @param failed 超出限制或解析失败的数量
     */
    record TextCoverage(long searchable, long partial, long pending, long empty, long failed) {}
    /** 正文按字面匹配，授权过滤先于分页。 */
    List<TextHit> searchText(
            UUID workspaceId,
            UUID actorId,
            boolean restrictedAssets,
            boolean restrictedFiles,
            String query,
            boolean currentOnly,
            long offset,
            int limit);
    /** 查询提取进度时同样限制到可预览的关联。 */
    TextCoverage textCoverage(
            UUID workspaceId, UUID actorId, boolean restrictedAssets, boolean restrictedFiles, boolean currentOnly);

    /** 按授权范围读取每份资产的封面候选，提供文件标识时只检查该文件。 */
    List<AssetFile> previews(
            UUID workspaceId,
            List<UUID> ids,
            UUID fileId,
            UUID actorId,
            boolean restrictedAssets,
            boolean restrictedFiles);

    /** 幂等建立资产与文件的关联。 */
    AssetFile createOrGet(AssetFile attachment);

    /** 按工作空间、资产与文件联合查询关联。 */
    Optional<AssetFile> find(UUID workspaceId, UUID assetId, UUID fileId);

    /** 按工作空间与资产分页查询关联文件。 */
    List<AssetFile> findByAsset(UUID workspaceId, UUID assetId, long offset, int limit);

    /** 仅共享底层文件不扩大取用资格；至少要有未撤回资产关联。 */
    boolean hasActiveAsset(UUID workspaceId, UUID fileId);

    /** 判断文件是否关联到指定用户可访问的未撤回资产。 */
    boolean hasAccessibleAsset(UUID workspaceId, UUID fileId, UUID actorId);

    /** 是否为仍处于制作暂存阶段、不能由普通资产入口读取文件的资产。 */
    boolean isWorkOrderStagingAsset(UUID workspaceId, UUID assetId);

    /** 分页查询资产文件关联，仅返回指定用户可见范围内的文件。 */
    List<AssetFile> findVisibleByAsset(UUID workspaceId, UUID assetId, UUID actorId, long offset, int limit);
}
