package com.contentaiops.platform.interfaces.rest.common;

import com.contentaiops.platform.application.context.RequestMetadata;
import com.contentaiops.platform.common.context.RequestContext;

/** 将 HTTP 过滤器中的追踪信息转换为应用层显式值对象。 */
public final class RequestMetadataFactory {
    private RequestMetadataFactory() {}

    public static RequestMetadata current() {
        return new RequestMetadata(RequestContext.requestId(), RequestContext.traceId());
    }
}
