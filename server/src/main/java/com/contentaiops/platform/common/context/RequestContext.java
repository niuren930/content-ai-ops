package com.contentaiops.platform.common.context;

/** HTTP 请求上下文持有者，仅由接口层与基础设施层写入和读取。 */
public final class RequestContext {
    private static final ThreadLocal<String> REQUEST_ID = new ThreadLocal<>();
    private static final ThreadLocal<String> TRACE_ID = new ThreadLocal<>();

    /** 工具类不允许实例化。 */
    private RequestContext() {}

    /** 绑定一次 HTTP 请求的请求 ID 和链路 ID。 */
    public static void set(String requestId, String traceId) {
        REQUEST_ID.set(requestId);
        TRACE_ID.set(traceId);
    }

    /** 返回当前线程绑定的请求 ID。 */
    public static String requestId() {
        return REQUEST_ID.get();
    }

    /** 返回当前线程绑定的链路 ID。 */
    public static String traceId() {
        return TRACE_ID.get();
    }

    /** 清理线程变量，避免线程复用时串联请求上下文。 */
    public static void clear() {
        REQUEST_ID.remove();
        TRACE_ID.remove();
    }
}
