package com.contentaiops.platform.application.port.in;

import java.util.UUID;

/** 当前请求主体端口：由接口适配器注入，隔离应用层对具体鉴权框架的依赖。 */
public interface CurrentUser {
    /** 返回当前已登录用户的 ID；未登录时抛出认证异常。 */
    UUID requireId();
}
