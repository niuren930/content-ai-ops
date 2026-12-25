package com.contentaiops.platform.security;

import java.util.UUID;
import cn.dev33.satoken.stp.StpUtil;
import org.springframework.stereotype.Component;

@Component
public class CurrentUser {
    public UUID requireId() {
        StpUtil.checkLogin();
        return UUID.fromString(StpUtil.getLoginIdAsString());
    }
}

