package com.contentaiops.platform.application.port.out.workspace;

import com.contentaiops.platform.domain.workspace.MemberInvitation;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 待接受邀请端口，写操作在空间成员锁内完成。 */
public interface InvitationRepository {
    /** 保存一份新签发的邀请。 */
    void insert(MemberInvitation invitation);
    /** 按空间及签发标识查找，不允许跨空间复用。 */
    Optional<MemberInvitation> find(UUID workspaceId, UUID invitationId);
    /** 判断是否已有待处理邀请，过期后须显式重发。 */
    boolean exists(UUID workspaceId, UUID recipientId);
    /** 仅删除指定空间中的本次签发。 */
    void remove(UUID workspaceId, UUID invitationId);
    /** 管理员可查看本空间未处理的邀请，包括已过期记录。 */
    List<MemberInvitation> list(UUID workspaceId, long offset, int limit);
    /** 与可见空间列表类似，账号收件箱只展示本人尚未过期的邀请。 */
    List<MemberInvitation> inbox(UUID recipientId, OffsetDateTime now, long offset, int limit);
}
