package com.contentaiops.platform.interfaces.rest.common;

import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.common.context.RequestContext;

/** 将 HTTP 过滤器中的追踪信息转换为应用层显式值对象。 */
public final class RequestMetadataFactory {
    /** 工具类不允许实例化。 */
    private RequestMetadataFactory() {}

    /** 从当前 HTTP 线程上下文读取请求 ID 和链路 ID。 */
    public static RequestMetadata current() {
        return new RequestMetadata(RequestContext.requestId(), RequestContext.traceId());
    }
}
