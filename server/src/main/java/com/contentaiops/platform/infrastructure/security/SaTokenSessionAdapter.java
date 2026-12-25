package com.contentaiops.platform.infrastructure.security;

import cn.dev33.satoken.stp.StpUtil;
import com.contentaiops.platform.application.port.out.identity.SessionPort;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** 基于 Sa-Token 的会话适配器。 */
@Component
public class SaTokenSessionAdapter implements SessionPort {

    /** 为指定用户创建 Sa-Token 会话并返回访问令牌。 */
    @Override
    public String login(UUID userId) {
        StpUtil.login(userId.toString());
        return StpUtil.getTokenInfo().getTokenValue();
    }

    /** 销毁当前请求关联的 Sa-Token 会话。 */
    @Override
    public void logout() {
        StpUtil.logout();
    }
}
