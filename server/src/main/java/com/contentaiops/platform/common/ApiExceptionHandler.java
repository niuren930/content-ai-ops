package com.contentaiops.platform.common;

import java.util.Map;
import cn.dev33.satoken.exception.SaTokenException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
/** 将认证、权限、校验和资源错误统一转换为 API 问题响应。 */
public class ApiExceptionHandler {
    /** 将 Sa-Token 未登录或会话异常转换为 401。 */
    @ExceptionHandler(SaTokenException.class)
    public ResponseEntity<Map<String, Object>> handleAuth(SaTokenException exception, HttpServletRequest request) {
        return error(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", exception.getMessage(), request);
    }

    /** 将工作空间或角色权限不足转换为 403。 */
    @ExceptionHandler(ApiExceptions.Forbidden.class)
    public ResponseEntity<Map<String, Object>> handleForbidden(ApiExceptions.Forbidden exception, HttpServletRequest request) {
        return error(HttpStatus.FORBIDDEN, "FORBIDDEN", exception.getMessage(), request);
    }

    /** 将资源不存在转换为 404。 */
    @ExceptionHandler(ApiExceptions.NotFound.class)
    public ResponseEntity<Map<String, Object>> handleNotFound(ApiExceptions.NotFound exception, HttpServletRequest request) {
        return error(HttpStatus.NOT_FOUND, "NOT_FOUND", exception.getMessage(), request);
    }

    /** 将重复创建等状态冲突转换为 409。 */
    @ExceptionHandler(ApiExceptions.Conflict.class)
    public ResponseEntity<Map<String, Object>> handleConflict(ApiExceptions.Conflict exception, HttpServletRequest request) {
        return error(HttpStatus.CONFLICT, "CONFLICT", exception.getMessage(), request);
    }

    /** 将业务参数和 Bean Validation 错误转换为 400。 */
    @ExceptionHandler({ApiExceptions.BadRequest.class, MethodArgumentNotValidException.class})
    public ResponseEntity<Map<String, Object>> handleBadRequest(Exception exception, HttpServletRequest request) {
        String detail = exception instanceof MethodArgumentNotValidException validation
                ? validation.getBindingResult().getFieldErrors().stream().findFirst()
                    .map(error -> error.getField() + ": " + error.getDefaultMessage()).orElse("Invalid request")
                : exception.getMessage();
        return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", detail, request);
    }

    /** 构造包含错误码、详情和 request_id 的统一响应体。 */
    private ResponseEntity<Map<String, Object>> error(HttpStatus status, String code, String detail, HttpServletRequest request) {
        return ResponseEntity.status(status).body(Map.of(
                "type", "https://content-ai-ops.dev/problems/" + code.toLowerCase(),
                "title", code,
                "status", status.value(),
                "detail", detail == null ? code : detail,
                "requestId", request.getHeader("X-Request-Id") == null ? "unknown" : request.getHeader("X-Request-Id")));
    }
}

