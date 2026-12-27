package com.contentaiops.platform.infrastructure.security;

import com.contentaiops.platform.common.context.RequestContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** 为每个请求补充并回写 request_id 和 trace_id。 */
@Component("contentAiOpsRequestContextFilter")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestContextFilter extends OncePerRequestFilter {
    /** 仅记录静态路由模板、追踪标识、状态和耗时。 */
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(RequestContextFilter.class);

    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9._:-]{1,128}");

    /** 绑定请求上下文、执行后续过滤器并在结束时清理线程变量。 */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String requestId = headerOrNew(request, "X-Request-Id");
        String traceId = headerOrNew(request, "X-Trace-Id");
        RequestContext.set(requestId, traceId);
        response.setHeader("X-Request-Id", requestId);
        response.setHeader("X-Trace-Id", traceId);
        long start = System.nanoTime();
        boolean completed = false;
        try {
            filterChain.doFilter(request, response);
            completed = true;
        } finally {
            RequestContext.clear();
            // 路由未知时不回落到原始路径。未处理异常可能尚未来得及设置响应状态。
            Object mapping = request.getAttribute(
                    org.springframework.web.servlet.HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            String route = mapping instanceof String template && template.startsWith("/api/v1/") ? template : "OTHER";
            String method =
                    switch (request.getMethod()) {
                        case "GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD" -> request.getMethod();
                        default -> "OTHER";
                    };
            LOG.info(
                    "event=http request_id={} trace_id={} method={} route={} status={} duration_ms={}",
                    requestId,
                    traceId,
                    method,
                    route,
                    completed ? response.getStatus() : 500,
                    java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
        }
    }

    /** 优先使用调用方传入且格式安全的 ID，否则生成新的 UUID，防止日志注入与超长头。 */
    private String headerOrNew(HttpServletRequest request, String header) {
        String value = request.getHeader(header);
        return value != null && SAFE_ID.matcher(value).matches()
                ? value
                : UUID.randomUUID().toString();
    }
}
