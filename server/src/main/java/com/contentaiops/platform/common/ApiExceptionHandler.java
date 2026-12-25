package com.contentaiops.platform.common;

import cn.dev33.satoken.exception.SaTokenException;
import com.contentaiops.platform.common.api.ApiError;
import com.contentaiops.platform.security.RequestContext;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingPathVariableException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
/** 将认证、权限、校验和资源错误统一转换为 API 问题响应。 */
public class ApiExceptionHandler {
    /** 将 Sa-Token 未登录或会话异常转换为 401。 */
    @ExceptionHandler(SaTokenException.class)
    public ResponseEntity<ApiError> handleAuth(SaTokenException exception, HttpServletRequest request) {
        return error(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", exception.getMessage(), request);
    }

    /** 将工作空间或角色权限不足转换为 403。 */
    @ExceptionHandler(ApiExceptions.Forbidden.class)
    public ResponseEntity<ApiError> handleForbidden(ApiExceptions.Forbidden exception, HttpServletRequest request) {
        return error(HttpStatus.FORBIDDEN, "FORBIDDEN", exception.getMessage(), request);
    }

    /** 将资源不存在转换为 404。 */
    @ExceptionHandler(ApiExceptions.NotFound.class)
    public ResponseEntity<ApiError> handleNotFound(ApiExceptions.NotFound exception, HttpServletRequest request) {
        return error(HttpStatus.NOT_FOUND, "NOT_FOUND", exception.getMessage(), request);
    }

    /** 将重复创建等状态冲突转换为 409。 */
    @ExceptionHandler(ApiExceptions.Conflict.class)
    public ResponseEntity<ApiError> handleConflict(ApiExceptions.Conflict exception, HttpServletRequest request) {
        return error(HttpStatus.CONFLICT, "CONFLICT", exception.getMessage(), request);
    }

    /** 将业务参数和 Bean Validation 错误转换为 400。 */
    @ExceptionHandler({ApiExceptions.BadRequest.class, MethodArgumentNotValidException.class,
            MethodArgumentTypeMismatchException.class, MissingRequestHeaderException.class,
            MissingPathVariableException.class})
    public ResponseEntity<ApiError> handleBadRequest(Exception exception, HttpServletRequest request) {
        String detail = exception instanceof MethodArgumentNotValidException validation
                ? validation.getBindingResult().getFieldErrors().stream().findFirst()
                    .map(error -> error.getField() + ": " + error.getDefaultMessage()).orElse("Invalid request")
                : exception.getMessage();
        return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", detail, request);
    }

    /** 将数据库唯一约束等并发冲突转换为 409。 */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> handleDataConflict(DataIntegrityViolationException exception,
            HttpServletRequest request) {
        return error(HttpStatus.CONFLICT, "CONFLICT", "Resource state conflicts with an existing record", request);
    }

    /** 防止未处理异常泄露内部实现细节，并保持错误协议统一。 */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception exception, HttpServletRequest request) {
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Internal server error", request);
    }

    /** 构造包含错误码、详情和 request_id 的统一响应体。 */
    private ResponseEntity<ApiError> error(HttpStatus status, String code, String detail, HttpServletRequest request) {
        String requestId = RequestContext.requestId();
        if (requestId == null || requestId.isBlank()) {
            requestId = request.getHeader("X-Request-Id");
        }
        return ResponseEntity.status(status).body(new ApiError(
                "https://content-ai-ops.dev/problems/" + code.toLowerCase(),
                code,
                status.value(),
                detail == null ? code : detail,
                requestId == null || requestId.isBlank() ? "unknown" : requestId));
    }
}

