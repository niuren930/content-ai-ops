package com.contentaiops.platform.security;

public final class RequestContext {
    private static final ThreadLocal<String> REQUEST_ID = new ThreadLocal<>();
    private static final ThreadLocal<String> TRACE_ID = new ThreadLocal<>();

    private RequestContext() {
    }

    public static void set(String requestId, String traceId) {
        REQUEST_ID.set(requestId);
        TRACE_ID.set(traceId);
    }

    public static String requestId() {
        return REQUEST_ID.get();
    }

    public static String traceId() {
        return TRACE_ID.get();
    }

    public static void clear() {
        REQUEST_ID.remove();
        TRACE_ID.remove();
    }
}

