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
public class ApiExceptionHandler {
    @ExceptionHandler(SaTokenException.class)
    public ResponseEntity<Map<String, Object>> handleAuth(SaTokenException exception, HttpServletRequest request) {
        return error(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", exception.getMessage(), request);
    }

    @ExceptionHandler(ApiExceptions.Forbidden.class)
    public ResponseEntity<Map<String, Object>> handleForbidden(ApiExceptions.Forbidden exception, HttpServletRequest request) {
        return error(HttpStatus.FORBIDDEN, "FORBIDDEN", exception.getMessage(), request);
    }

    @ExceptionHandler(ApiExceptions.NotFound.class)
    public ResponseEntity<Map<String, Object>> handleNotFound(ApiExceptions.NotFound exception, HttpServletRequest request) {
        return error(HttpStatus.NOT_FOUND, "NOT_FOUND", exception.getMessage(), request);
    }

    @ExceptionHandler(ApiExceptions.Conflict.class)
    public ResponseEntity<Map<String, Object>> handleConflict(ApiExceptions.Conflict exception, HttpServletRequest request) {
        return error(HttpStatus.CONFLICT, "CONFLICT", exception.getMessage(), request);
    }

    @ExceptionHandler({ApiExceptions.BadRequest.class, MethodArgumentNotValidException.class})
    public ResponseEntity<Map<String, Object>> handleBadRequest(Exception exception, HttpServletRequest request) {
        String detail = exception instanceof MethodArgumentNotValidException validation
                ? validation.getBindingResult().getFieldErrors().stream().findFirst()
                    .map(error -> error.getField() + ": " + error.getDefaultMessage()).orElse("Invalid request")
                : exception.getMessage();
        return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", detail, request);
    }

    private ResponseEntity<Map<String, Object>> error(HttpStatus status, String code, String detail, HttpServletRequest request) {
        return ResponseEntity.status(status).body(Map.of(
                "type", "https://content-ai-ops.dev/problems/" + code.toLowerCase(),
                "title", code,
                "status", status.value(),
                "detail", detail == null ? code : detail,
                "requestId", request.getHeader("X-Request-Id") == null ? "unknown" : request.getHeader("X-Request-Id")));
    }
}

