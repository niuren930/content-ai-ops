package com.contentaiops.platform.common;

import cn.dev33.satoken.exception.SaTokenException;
import com.contentaiops.platform.application.port.in.RequestContext;
import com.contentaiops.platform.common.api.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** 将认证、权限、校验和资源错误统一转换为 Problem Details 响应。 */
@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);
    private static final String TYPE_PREFIX = "https://content-ai-ops.dev/problems/";

    /** 将 Sa-Token 未登录或会话异常转换为 401。 */
    @ExceptionHandler(SaTokenException.class)
    public ResponseEntity<ApiError> handleAuth(SaTokenException exception, HttpServletRequest request) {
        return error(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "Authentication is required", null, request);
    }

    /** 将权限不足转换为 403。 */
    @ExceptionHandler(ApiExceptions.Forbidden.class)
    public ResponseEntity<ApiError> handleForbidden(ApiExceptions.Forbidden exception, HttpServletRequest request) {
        return error(HttpStatus.FORBIDDEN, "FORBIDDEN", exception.getMessage(), null, request);
    }

    /** 将资源不存在转换为 404。 */
    @ExceptionHandler({ApiExceptions.NotFound.class, NoResourceFoundException.class})
    public ResponseEntity<ApiError> handleNotFound(Exception exception, HttpServletRequest request) {
        String detail = exception instanceof ApiExceptions.NotFound ? exception.getMessage() : "Resource not found";
        return error(HttpStatus.NOT_FOUND, "NOT_FOUND", detail, null, request);
    }

    /** 将重复创建等状态冲突转换为 409。 */
    @ExceptionHandler({ApiExceptions.Conflict.class, DuplicateKeyException.class})
    public ResponseEntity<ApiError> handleConflict(Exception exception, HttpServletRequest request) {
        String detail = exception instanceof ApiExceptions.Conflict
                ? exception.getMessage()
                : "Resource state conflicts with an existing record";
        return error(HttpStatus.CONFLICT, "CONFLICT", detail, null, request);
    }

    /** 将业务参数和 Bean Validation 错误转换为 400。 */
    @ExceptionHandler({
        ApiExceptions.BadRequest.class,
        MethodArgumentNotValidException.class,
        MethodArgumentTypeMismatchException.class,
        MissingRequestHeaderException.class,
        HttpMessageNotReadableException.class,
        IllegalStateException.class,
        ConstraintViolationException.class
    })
    public ResponseEntity<ApiError> handleBadRequest(Exception exception, HttpServletRequest request) {
        String detail;
        if (exception instanceof MethodArgumentNotValidException validation) {
            detail = validation.getBindingResult().getFieldErrors().stream()
                    .map(error -> error.getField() + ": " + error.getDefaultMessage())
                    .findFirst()
                    .orElse("Invalid request");
        } else if (exception instanceof ConstraintViolationException violation) {
            detail = violation.getConstraintViolations().stream()
                    .map(ConstraintViolation::getMessage)
                    .findFirst()
                    .orElse("Invalid request");
        } else {
            detail = exception.getMessage();
        }
        return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", detail, null, request);
    }

    /** 将数据库完整性违规（非唯一键）转换为 409，并记录告警日志。 */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> handleDataConflict(
            DataIntegrityViolationException exception, HttpServletRequest request) {
        log.warn(
                "Data integrity violation: {}", exception.getMostSpecificCause().getMessage());
        return error(
                HttpStatus.CONFLICT, "CONFLICT", "Resource state conflicts with an existing record", null, request);
    }

    /** 防止未处理异常泄露内部实现细节，并记录带 request_id 的错误日志。 */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception exception, HttpServletRequest request) {
        log.error(
                "Unhandled exception requestId={} path={}",
                RequestContext.requestId(),
                request.getRequestURI(),
                exception);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Internal server error", null, request);
    }

    private ResponseEntity<ApiError> error(
            HttpStatus status, String code, String detail, String instance, HttpServletRequest request) {
        String resolvedInstance = instance == null ? request.getRequestURI() : instance;
        String requestId = RequestContext.requestId();
        if (requestId == null || requestId.isBlank()) {
            requestId = request.getHeader("X-Request-Id");
        }
        ApiError body = new ApiError(
                TYPE_PREFIX + code.toLowerCase(),
                code,
                status.value(),
                detail,
                resolvedInstance,
                requestId == null || requestId.isBlank() ? "unknown" : requestId,
                code);
        return ResponseEntity.status(status).body(body);
    }
}
