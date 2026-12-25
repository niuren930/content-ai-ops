package com.contentaiops.platform.security;

import java.io.IOException;
import java.util.UUID;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component("contentAiOpsRequestContextFilter")
@Order(Ordered.HIGHEST_PRECEDENCE)
/** 为每个请求补充并回写 request_id 和 trace_id。 */
public class RequestContextFilter extends OncePerRequestFilter {
    /** 绑定请求上下文、执行后续过滤器并在结束时清理线程变量。 */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String requestId = headerOrNew(request, "X-Request-Id");
        String traceId = headerOrNew(request, "X-Trace-Id");
        RequestContext.set(requestId, traceId);
        response.setHeader("X-Request-Id", requestId);
        response.setHeader("X-Trace-Id", traceId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            RequestContext.clear();
        }
    }

    /** 优先使用调用方传入的 ID，没有时生成新的 UUID。 */
    private String headerOrNew(HttpServletRequest request, String header) {
        String value = request.getHeader(header);
        return value == null || value.isBlank() ? UUID.randomUUID().toString() : value;
    }
}

