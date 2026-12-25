package com.contentaiops.platform.infrastructure.security;

import cn.dev33.satoken.stp.StpUtil;
import com.contentaiops.platform.application.port.out.identity.SessionPort;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** 基于 Sa-Token 的会话适配器。 */
@Component
public class SaTokenSessionAdapter implements SessionPort {

    @Override
    public String login(UUID userId) {
        StpUtil.login(userId.toString());
        return StpUtil.getTokenInfo().getTokenValue();
    }

    @Override
    public void logout() {
        StpUtil.logout();
    }
}
