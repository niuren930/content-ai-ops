package com.contentaiops.platform.interfaces.rest.common;

/** 统一错误响应，遵循 RFC 9457 Problem Details。 */
public record ApiError(
        String type, String title, int status, String detail, String instance, String requestId, String code) {}
