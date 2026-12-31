package com.contentaiops.platform.application.port.out.asset;

import com.contentaiops.platform.domain.asset.Asset;
import com.contentaiops.platform.domain.asset.AssetFolder;
import com.contentaiops.platform.domain.asset.TeamFolder;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 内容资产持久化端口。
 *
 * <p>多租户约束：所有按 ID 的查询必须同时携带 workspaceId，禁止仅凭资源 ID 定位。
 */
public interface AssetRepository {
    /** 只读的个人标记和团队标签行，按资产标识合并。
     * @param assetId 资产标识
     * @param favorite 当前用户是否收藏
     * @param label 一个团队标签，没有时为空
     */
    record Mark(UUID assetId, boolean favorite, String label) {}

    /** 同一空间的两级目录，应用层负责裁剪受众。 */
    List<TeamFolder> teamFolders(UUID ws);

    /** 按原版本保存目录，新建时版本为零。 */
    void saveTeamFolder(UUID ws, TeamFolder folder);

    /** 仅可删除无子目录的文件夹。 */
    void deleteTeamFolder(UUID ws, UUID id, long version);

    /** 批量修改前校验所有内容在书写范围内并按标识上锁。 */
    List<UUID> lockWritable(UUID ws, UUID author, List<UUID> ids);

    /** 批量获取原始归类以验证源目录的可见性。 */
    List<UUID> placements(UUID ws, List<UUID> ids);

    /** 将所选内容归入团队目录，目标为空时移出。 */
    void place(UUID ws, UUID folder, List<UUID> ids);

    /** 按页获取已通过可见性核验的收藏状态和标签。 */
    List<Mark> marks(UUID ws, UUID owner, List<UUID> ids);

    /** 收藏状态与访问时间互不覆盖，空值表示记录访问。 */
    void bookmark(UUID ws, UUID owner, UUID asset, Boolean favorite);

    /** 增删一个共享标签，保留其他人的标记。 */
    void label(UUID ws, List<UUID> ids, String label, boolean remove);

    /** 个人目录始终按空间和当前账号查询。 */
    List<AssetFolder> folders(UUID workspaceId, UUID ownerId);

    /** 校验文件夹归属，可选行锁防止移动期间被删除。 */
    Optional<AssetFolder> folder(UUID workspaceId, UUID ownerId, UUID id, boolean lock);

    /** 写入新目录或按旧版号更新个人文件夹名称。 */
    void saveFolder(UUID workspaceId, UUID ownerId, AssetFolder folder, boolean create);

    /** 仅删除个人归类关联，资产本身不参与级联。 */
    void deleteFolder(UUID workspaceId, UUID ownerId, UUID id, long version);

    /** 复用目录可见范围核对整个批次。 */
    int countVisible(UUID workspaceId, UUID restrictedActor, List<UUID> assetIds);

    /** 将所选内容放进指定个人文件夹，目标为空时解除归类。 */
    void fileAssets(UUID workspaceId, UUID ownerId, UUID folderId, List<UUID> assetIds);

    /** 新增资产并返回持久化后的领域对象。 */
    Asset create(Asset asset);

    /** 按预期版本号更新资产；版本冲突时抛出业务异常。 */
    Asset update(Asset asset);

    /** 按工作空间和分页窗口查询资产。 */
    List<Asset> findByWorkspace(UUID workspaceId, long offset, int limit);

    /** 在授权范围内先筛选再分页，restrictedActor 非空时仅查该用户可见的非暂存资产。 */
    List<Asset> search(UUID workspaceId, UUID restrictedActor, AssetListFilter filter, long offset, int limit);

    /** 按工作空间与资产 ID 联合查询，防止跨租户读取。 */
    Optional<Asset> findById(UUID workspaceId, UUID id);

    /** 登记资产创建人，用于受制作范围限制时的归属与可见性判断。 */
    void recordCreator(UUID workspaceId, UUID assetId, UUID actorId);

    /** 将制作单暂存资产的上传范围转给新受派制作人。 */
    void replaceCreator(UUID workspaceId, UUID assetId, UUID actorId);

    /** 清除制作单暂存资产的原制作人上传范围。 */
    void clearCreator(UUID workspaceId, UUID assetId);

    /** 判断资产是否对指定用户可见，涵盖归属人、制作单暂存范围等可见规则。 */
    boolean isVisibleTo(UUID workspaceId, UUID assetId, UUID actorId);

    /** 判断资产是否由指定用户创建或归属该用户制作。 */
    boolean isOwnedBy(UUID workspaceId, UUID assetId, UUID actorId);

    /** 是否为尚未成为正式新资产目标的制作单暂存资产。 */
    boolean isWorkOrderStaging(UUID workspaceId, UUID assetId);

    /** 分页查询对指定用户可见的资产列表。 */
    List<Asset> findVisible(UUID workspaceId, UUID actorId, long offset, int limit);

    /** 查询同摘要文件已关联的未撤回未暂存资产；ownerId 非空时仅返回该用户创建的资产。 */
    List<Asset> findCandidatesByFile(UUID workspaceId, UUID fileObjectId, UUID ownerId);

    /** 查询同名且未撤回未暂存的资产；ownerId 非空时仅返回该用户创建的资产。 */
    List<Asset> findCandidatesByTitle(UUID workspaceId, String title, UUID ownerId);
}
