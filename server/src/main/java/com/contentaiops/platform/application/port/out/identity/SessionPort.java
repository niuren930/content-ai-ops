package com.contentaiops.platform.application.port.out.identity;

import java.util.UUID;

/** 会话端口：隔离应用层对具体鉴权框架的依赖。 */
public interface SessionPort {
    /** 为指定用户建立会话并返回访问令牌。 */
    String login(UUID userId);

    /** 销毁当前会话。 */
    void logout();
}
