package com.contentaiops.platform.application.context;

/**
 * 应用用例显式接收的请求追踪元数据，不依赖 HTTP 线程上下文。
 *
 * @param requestId 请求追踪 ID
 * @param traceId 链路追踪 ID
 */
public record RequestMetadata(String requestId, String traceId) {}
