package com.contentaiops.platform.infrastructure.security;

import cn.dev33.satoken.stp.StpUtil;
import com.contentaiops.platform.application.port.in.CurrentUser;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** 基于 Sa-Token 的当前用户解析适配器。 */
@Component
public class SaTokenCurrentUser implements CurrentUser {

    /** 校验登录状态并解析当前用户 UUID。 */
    @Override
    public UUID requireId() {
        StpUtil.checkLogin();
        return UUID.fromString(StpUtil.getLoginIdAsString());
    }
}
