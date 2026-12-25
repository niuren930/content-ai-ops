package com.contentaiops.platform.interfaces.rest.common;

import cn.dev33.satoken.exception.SaTokenException;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.common.context.RequestContext;
import com.contentaiops.platform.domain.asset.AssetStateException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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

    @ExceptionHandler(SaTokenException.class)
    public ResponseEntity<ApiError> handleAuth(SaTokenException exception, HttpServletRequest request) {
        return error(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", "Authentication is required", request);
    }

    @ExceptionHandler(ApplicationExceptions.Forbidden.class)
    public ResponseEntity<ApiError> handleForbidden(
            ApplicationExceptions.Forbidden exception, HttpServletRequest request) {
        return error(HttpStatus.FORBIDDEN, "FORBIDDEN", exception.getMessage(), request);
    }

    @ExceptionHandler({ApplicationExceptions.NotFound.class, NoResourceFoundException.class})
    public ResponseEntity<ApiError> handleNotFound(Exception exception, HttpServletRequest request) {
        String detail =
                exception instanceof ApplicationExceptions.NotFound ? exception.getMessage() : "Resource not found";
        return error(HttpStatus.NOT_FOUND, "NOT_FOUND", detail, request);
    }

    @ExceptionHandler({ApplicationExceptions.Conflict.class, DuplicateKeyException.class})
    public ResponseEntity<ApiError> handleConflict(Exception exception, HttpServletRequest request) {
        String detail = exception instanceof ApplicationExceptions.Conflict
                ? exception.getMessage()
                : "Resource state conflicts with an existing record";
        return error(HttpStatus.CONFLICT, "CONFLICT", detail, request);
    }

    @ExceptionHandler(AssetStateException.class)
    public ResponseEntity<ApiError> handleAssetStateConflict(
            AssetStateException exception, HttpServletRequest request) {
        return error(HttpStatus.CONFLICT, "ASSET_STATE_CONFLICT", exception.getMessage(), request);
    }

    @ExceptionHandler({
        ApplicationExceptions.BadRequest.class,
        MethodArgumentNotValidException.class,
        MethodArgumentTypeMismatchException.class,
        MissingRequestHeaderException.class,
        HttpMessageNotReadableException.class,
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
        return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", detail, request);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> handleDataConflict(
            DataIntegrityViolationException exception, HttpServletRequest request) {
        log.warn(
                "Data integrity violation: {}", exception.getMostSpecificCause().getMessage());
        return error(HttpStatus.CONFLICT, "CONFLICT", "Resource state conflicts with an existing record", request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception exception, HttpServletRequest request) {
        log.error(
                "Unhandled exception requestId={} path={}",
                RequestContext.requestId(),
                request.getRequestURI(),
                exception);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Internal server error", request);
    }

    private ResponseEntity<ApiError> error(HttpStatus status, String code, String detail, HttpServletRequest request) {
        String requestId = RequestContext.requestId();
        if (requestId == null || requestId.isBlank()) {
            requestId = request.getHeader("X-Request-Id");
        }
        ApiError body = new ApiError(
                TYPE_PREFIX + code.toLowerCase(),
                code,
                status.value(),
                detail,
                request.getRequestURI(),
                requestId == null || requestId.isBlank() ? "unknown" : requestId,
                code);
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(body);
    }
}
