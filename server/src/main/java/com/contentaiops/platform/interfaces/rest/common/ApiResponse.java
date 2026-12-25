package com.contentaiops.platform.interfaces.rest.common;

import com.contentaiops.platform.common.context.RequestContext;
import com.fasterxml.jackson.annotation.JsonInclude;

/** 统一的成功响应体。所有业务接口通过 data 返回实际结果。 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ApiResponse<T>(String code, String message, T data, String requestId) {
    /** 使用请求上下文中的请求 ID 包装成功响应。 */
    public static <T> ApiResponse<T> success(T data) {
        return new ApiResponse<>("OK", "success", data, RequestContext.requestId());
    }
}
