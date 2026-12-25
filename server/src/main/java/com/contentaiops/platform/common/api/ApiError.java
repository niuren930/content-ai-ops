package com.contentaiops.platform.common.api;

/** 统一的错误响应体，字段保持与 RFC 7807 风格兼容。 */
public record ApiError(String type, String title, int status, String detail, String requestId) {
}
