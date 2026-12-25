package com.contentaiops.platform.common.api;

/**
 * 统一的错误响应体，遵循 RFC 9457（原 RFC 7807）Problem Details。
 *
 * @param type      指向错误类型说明的 URI
 * @param title     人类可读的错误标题（即错误码，如 BAD_REQUEST）
 * @param status    HTTP 状态码
 * @param detail    错误详情
 * @param instance  发生错误的请求路径
 * @param requestId 请求追踪 ID，便于日志关联
 * @param code      机器可读的稳定错误码
 */
public record ApiError(
        String type, String title, int status, String detail, String instance, String requestId, String code) {}
