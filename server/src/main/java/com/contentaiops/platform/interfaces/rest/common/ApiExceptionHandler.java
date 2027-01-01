package com.contentaiops.platform.interfaces.rest.common;

import cn.dev33.satoken.exception.SaTokenException;
import com.contentaiops.platform.application.error.ApplicationExceptions;
import com.contentaiops.platform.application.error.ErrorMessages;
import com.contentaiops.platform.common.context.RequestContext;
import com.contentaiops.platform.domain.asset.AssetStateException;
import com.contentaiops.platform.domain.distribution.ReleaseStateException;
import com.contentaiops.platform.domain.feedback.FeedbackStateException;
import com.contentaiops.platform.domain.file.InvalidFileException;
import com.contentaiops.platform.domain.importing.ImportJobStateException;
import com.contentaiops.platform.domain.planning.PlanningStateException;
import com.contentaiops.platform.domain.upload.UploadJobStateException;
import com.contentaiops.platform.domain.workorder.WorkOrderStateException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import java.util.Comparator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** 将认证、权限、校验和资源错误统一转换为 Problem Details 响应。 */
@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);
    private static final String TYPE_PREFIX = "https://content-ai-ops.dev/problems/";

    private final long maxUploadBytes;

    /** 读取单文件大小上限配置，使容器层 413 响应也能返回具体限制值。 */
    public ApiExceptionHandler(@Value("${content-ai-ops.storage.max-file-size:25MB}") DataSize maxFileSize) {
        this.maxUploadBytes = maxFileSize.toBytes();
    }

    /** 将 Sa-Token 登录校验异常转换为 401 问题响应。 */
    @ExceptionHandler(SaTokenException.class)
    public ResponseEntity<ApiError> handleAuth(SaTokenException exception, HttpServletRequest request) {
        // 未登录或登录态失效统一返回 401，避免暴露令牌校验细节
        return error(HttpStatus.UNAUTHORIZED, "AUTH_REQUIRED", ErrorMessages.AUTHENTICATION_REQUIRED, request);
    }

    /** 将应用层权限不足异常转换为 403 问题响应。 */
    @ExceptionHandler(ApplicationExceptions.Forbidden.class)
    public ResponseEntity<ApiError> handleForbidden(
            ApplicationExceptions.Forbidden exception, HttpServletRequest request) {
        // 权限或可见性拒绝统一返回 403 并使用业务层给出的中文原因
        return error(HttpStatus.FORBIDDEN, "FORBIDDEN", exception.getMessage(), request);
    }

    /** 将资源不存在异常统一转换为 404 问题响应。 */
    @ExceptionHandler({ApplicationExceptions.NotFound.class, NoResourceFoundException.class})
    public ResponseEntity<ApiError> handleNotFound(Exception exception, HttpServletRequest request) {
        // 应用层资源不存在保留业务提示，静态资源未命中则返回通用提示
        String detail = exception instanceof ApplicationExceptions.NotFound
                ? exception.getMessage()
                : ErrorMessages.RESOURCE_NOT_FOUND;
        return error(HttpStatus.NOT_FOUND, "NOT_FOUND", detail, request);
    }

    /** 整理服务失败只影响本次建议，由调用方决定是否保留手工输入。 */
    @ExceptionHandler(ApplicationExceptions.AdviceUnavailable.class)
    public ResponseEntity<ApiError> handleAdvice(
            ApplicationExceptions.AdviceUnavailable failure, HttpServletRequest request) {
        return error(
                failure.quota ? HttpStatus.TOO_MANY_REQUESTS : HttpStatus.SERVICE_UNAVAILABLE,
                failure.quota ? "QUOTA_EXCEEDED" : "ADVICE_UNAVAILABLE",
                failure.getMessage(),
                request);
    }

    /** 扩展预检独立标记过期、缺失前置条件与规则故障。 */
    @ExceptionHandler(com.contentaiops.platform.application.extension.ExtensionFailure.class)
    public ResponseEntity<ApiError> industry(
            com.contentaiops.platform.application.extension.ExtensionFailure failure, HttpServletRequest request) {
        var status =
                switch (failure.code) {
                    case STALE_VERSION -> HttpStatus.PRECONDITION_FAILED;
                    case PRECONDITION_REQUIRED -> HttpStatus.PRECONDITION_REQUIRED;
                    case EXT_TIMEOUT, EXT_BAD_RESULT -> HttpStatus.SERVICE_UNAVAILABLE;
                    default -> HttpStatus.CONFLICT;
                };
        return error(status, failure.code.name(), failure.getMessage(), request);
    }

    /** 将业务冲突和数据库唯一键冲突转换为 409 问题响应。 */
    @ExceptionHandler({ApplicationExceptions.Conflict.class, DuplicateKeyException.class})
    public ResponseEntity<ApiError> handleConflict(Exception exception, HttpServletRequest request) {
        // 业务冲突透出具体原因，数据库唯一键冲突统一使用通用冲突提示
        String detail = exception instanceof ApplicationExceptions.Conflict
                ? exception.getMessage()
                : ErrorMessages.RESOURCE_CONFLICT;
        return error(HttpStatus.CONFLICT, "CONFLICT", detail, request);
    }

    /** 将资产状态流转失败转换为 409 问题响应。 */
    @ExceptionHandler(AssetStateException.class)
    public ResponseEntity<ApiError> handleAssetStateConflict(
            AssetStateException exception, HttpServletRequest request) {
        // 资产状态非法流转映射为专用冲突错误码，便于客户端区分
        return error(HttpStatus.CONFLICT, "ASSET_STATE_CONFLICT", exception.getMessage(), request);
    }

    /** 将计划、制作、发布和反馈状态流转失败转换为 409 问题响应。 */
    @ExceptionHandler({
        PlanningStateException.class,
        WorkOrderStateException.class,
        ReleaseStateException.class,
        FeedbackStateException.class,
        UploadJobStateException.class,
        ImportJobStateException.class
    })
    public ResponseEntity<ApiError> handlePlanningStateConflict(
            RuntimeException exception, HttpServletRequest request) {
        // 计划、制作、发布、反馈及任务状态流转冲突统一映射为工作流冲突
        return error(HttpStatus.CONFLICT, "WORKFLOW_STATE_CONFLICT", exception.getMessage(), request);
    }

    /** 将文件存储故障转换为不泄露内部路径的 500 问题响应。 */
    @ExceptionHandler(ApplicationExceptions.StorageFailure.class)
    public ResponseEntity<ApiError> handleStorageFailure(
            ApplicationExceptions.StorageFailure exception, HttpServletRequest request) {
        // 只写固定分类和异常类型，异常消息与堆栈可能含 SQL、凭证或文件路径。
        log.error(
                "event=storage request_id={} trace_id={} error_type={}",
                RequestContext.requestId(),
                RequestContext.traceId(),
                exception.getClass().getSimpleName());
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "FILE_STORAGE_ERROR", exception.getMessage(), request);
    }

    /** 将容器层拦截的超大上传转换为 413 问题响应，并返回具体大小限制。 */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiError> handleMaxUploadSize(
            MaxUploadSizeExceededException exception, HttpServletRequest request) {
        // 使用启动时解析的单文件大小上限拼装 413 提示
        return error(
                HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", ErrorMessages.fileTooLarge(maxUploadBytes), request);
    }

    /** 将参数校验与请求解析异常转换为中文 400 问题响应。 */
    @ExceptionHandler({
        ApplicationExceptions.BadRequest.class,
        IllegalArgumentException.class,
        InvalidFileException.class,
        MethodArgumentNotValidException.class,
        MethodArgumentTypeMismatchException.class,
        MissingRequestHeaderException.class,
        MissingServletRequestPartException.class,
        HttpMessageNotReadableException.class,
        ConstraintViolationException.class
    })
    public ResponseEntity<ApiError> handleBadRequest(Exception exception, HttpServletRequest request) {
        String detail;
        // 按异常类型提取最贴近用户的中文校验提示，优先返回必填字段错误
        if (exception instanceof MethodArgumentNotValidException validation) {
            detail = validation.getBindingResult().getFieldErrors().stream()
                    .sorted(Comparator.comparingInt(ApiExceptionHandler::fieldErrorPriority))
                    .map(FieldError::getDefaultMessage)
                    .findFirst()
                    .orElse(ErrorMessages.INVALID_REQUEST);
        } else if (exception instanceof ConstraintViolationException violation) {
            detail = violation.getConstraintViolations().stream()
                    .map(ConstraintViolation::getMessage)
                    .findFirst()
                    .orElse(ErrorMessages.INVALID_REQUEST);
        } else if (exception instanceof MethodArgumentTypeMismatchException) {
            detail = ErrorMessages.INVALID_PARAMETER_TYPE;
        } else if (exception instanceof MissingRequestHeaderException) {
            detail = ErrorMessages.MISSING_REQUEST_HEADER;
        } else if (exception instanceof MissingServletRequestPartException) {
            detail = ErrorMessages.FILE_REQUIRED;
        } else if (exception instanceof HttpMessageNotReadableException) {
            detail = ErrorMessages.MALFORMED_REQUEST_BODY;
        } else {
            String message = exception.getMessage();
            detail = message == null || message.isBlank() ? ErrorMessages.INVALID_REQUEST : message;
        }
        return error(HttpStatus.BAD_REQUEST, "BAD_REQUEST", detail, request);
    }

    /** 将未归类的数据库完整性异常转换为通用冲突提示，并记录内部原因。 */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> handleDataConflict(
            DataIntegrityViolationException exception, HttpServletRequest request) {
        // 只写固定分类和异常类型，异常消息与堆栈可能含 SQL、凭证或文件路径。
        log.warn(
                "event=integrity request_id={} trace_id={} error_type={}",
                RequestContext.requestId(),
                RequestContext.traceId(),
                exception.getClass().getSimpleName());
        return error(HttpStatus.CONFLICT, "CONFLICT", ErrorMessages.RESOURCE_CONFLICT, request);
    }

    /** 兜底处理未预期异常，隐藏内部细节并输出可关联的请求日志。 */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception exception, HttpServletRequest request) {
        // 只写固定分类和异常类型，异常消息与堆栈可能含 SQL、凭证或文件路径。
        log.error(
                "event=unexpected request_id={} trace_id={} error_type={}",
                RequestContext.requestId(),
                RequestContext.traceId(),
                exception.getClass().getSimpleName());
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", ErrorMessages.INTERNAL_SERVER_ERROR, request);
    }

    /** 必填类约束优先于长度、格式等其他约束，空值先返回“不能为空”提示。 */
    private static int fieldErrorPriority(FieldError error) {
        // 必填类约束返回 0 排在长度、格式等约束之前
        String code = error.getCode();
        return "NotBlank".equals(code) || "NotNull".equals(code) || "NotEmpty".equals(code) ? 0 : 1;
    }

    /** 组装统一 RFC 9457 错误响应，并补全请求 ID 与响应类型。 */
    private ResponseEntity<ApiError> error(HttpStatus status, String code, String detail, HttpServletRequest request) {
        // 优先取线程上下文中的请求 ID，缺失时回退请求头，仍缺失则标记 unknown
        String requestId = RequestContext.requestId();
        if (requestId == null || requestId.isBlank()) {
            requestId = request.getHeader("X-Request-Id");
        }
        // 按错误码生成问题类型 URI，并使用 application/problem+json 响应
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
