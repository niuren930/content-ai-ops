package com.contentaiops.platform.security;

import java.util.UUID;
import cn.dev33.satoken.stp.StpUtil;
import org.springframework.stereotype.Component;

@Component
/** 从 Sa-Token 会话中解析当前已登录用户。 */
public class CurrentUser {
    /** 校验登录状态并返回当前用户的 UUID。 */
    public UUID requireId() {
        StpUtil.checkLogin();
        return UUID.fromString(StpUtil.getLoginIdAsString());
    }
}

