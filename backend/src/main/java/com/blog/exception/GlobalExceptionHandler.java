package com.blog.exception;

import com.blog.api.response.ApiResponse;
import com.blog.common.ErrorCode;
import org.apache.ibatis.exceptions.PersistenceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.validation.BindException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.NoHandlerFoundException;

import javax.servlet.http.HttpServletRequest;
import javax.validation.ConstraintViolation;
import javax.validation.ConstraintViolationException;
import java.net.ConnectException;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.sql.SQLTransientException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 全局 RESTful 异常处理器。
 * <p>
 * 将业务异常、Bean Validation 校验失败、分页边界（10.15）与批量删除（10.16）非法入参、
 * 数据库/MyBatis 持久化故障（D-01，区分 503 不可用与 500 数据库异常）以及未预期异常
 * 统一转换为标准 {@link ApiResponse} 错误信封，避免向客户端泄漏内部堆栈或 SQL 细节。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /**
     * 处理结构化业务异常。
     */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusinessException(
            BusinessException ex,
            HttpServletRequest request
    ) {
        ErrorCode errorCode = ex.getErrorCode();
        if (errorCode.getHttpStatus().is5xxServerError()) {
            LOGGER.error(
                    "[GlobalExceptionHandler] 服务端业务异常，code={}，method={}，uri={}",
                    errorCode.getCode(),
                    safeMethod(request),
                    safeUri(request),
                    ex
            );
        } else {
            LOGGER.warn(
                    "[GlobalExceptionHandler] 业务拒绝，code={}，status={}，method={}，uri={}，message={}",
                    errorCode.getCode(),
                    errorCode.getStatus(),
                    safeMethod(request),
                    safeUri(request),
                    ex.getMessage()
            );
        }
        return ResponseEntity.status(errorCode.getHttpStatus())
                .body(ApiResponse.error(errorCode, ex.getMessage(), ex.getFieldErrors()));
    }

    /**
     * 处理 {@code @RequestBody @Valid} 参数校验失败。
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex,
            HttpServletRequest request
    ) {
        return buildValidationResponse(ex.getBindingResult(), request);
    }

    /**
     * 处理表单/查询对象数据绑定与校验失败。
     */
    @ExceptionHandler(BindException.class)
    public ResponseEntity<ApiResponse<Void>> handleBindException(
            BindException ex,
            HttpServletRequest request
    ) {
        return buildValidationResponse(ex.getBindingResult(), request);
    }

    /**
     * 处理方法参数级 {@code @Validated} 约束校验失败（如 {@code @Min}/{@code @Max}/{@code @Positive}）。
     */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResponse<Void>> handleConstraintViolation(
            ConstraintViolationException ex,
            HttpServletRequest request
    ) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        if (ex.getConstraintViolations() != null) {
            for (ConstraintViolation<?> violation : ex.getConstraintViolations()) {
                String path = violation.getPropertyPath() == null ? "param" : violation.getPropertyPath().toString();
                int lastDot = path.lastIndexOf('.');
                String field = lastDot >= 0 && lastDot + 1 < path.length()
                        ? path.substring(lastDot + 1)
                        : path;
                fieldErrors.putIfAbsent(field, violation.getMessage());
            }
        }
        LOGGER.warn(
                "[GlobalExceptionHandler] 参数约束校验失败，method={}，uri={}，fields={}",
                safeMethod(request),
                safeUri(request),
                fieldErrors.keySet()
        );
        return ResponseEntity.status(ErrorCode.VALIDATION_ERROR.getHttpStatus())
                .body(ApiResponse.error(
                        ErrorCode.VALIDATION_ERROR,
                        ErrorCode.VALIDATION_ERROR.getDefaultMessage(),
                        fieldErrors.isEmpty() ? null : fieldErrors
                ));
    }

    /**
     * 处理路径变量或查询参数类型转换失败（含 10.15 超大整数导致 {@code int} 溢出解析失败）。
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Void>> handleTypeMismatch(
            MethodArgumentTypeMismatchException ex,
            HttpServletRequest request
    ) {
        String paramName = ex.getName() != null && !ex.getName().isBlank() ? ex.getName() : "param";
        String detail = paramName + " 参数格式不正确";
        LOGGER.warn(
                "[GlobalExceptionHandler] 参数类型转换失败，param={}，method={}，uri={}",
                paramName,
                safeMethod(request),
                safeUri(request)
        );
        return ResponseEntity.status(ErrorCode.VALIDATION_ERROR.getHttpStatus())
                .body(ApiResponse.error(
                        ErrorCode.VALIDATION_ERROR,
                        ErrorCode.VALIDATION_ERROR.getDefaultMessage(),
                        Collections.singletonMap(paramName, detail)
                ));
    }

    /**
     * 处理缺少必填查询参数异常。
     */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingParameter(
            MissingServletRequestParameterException ex,
            HttpServletRequest request
    ) {
        String paramName = ex.getParameterName();
        LOGGER.warn(
                "[GlobalExceptionHandler] 缺少必填请求参数，param={}，method={}，uri={}",
                paramName,
                safeMethod(request),
                safeUri(request)
        );
        return ResponseEntity.status(ErrorCode.VALIDATION_ERROR.getHttpStatus())
                .body(ApiResponse.error(
                        ErrorCode.VALIDATION_ERROR,
                        ErrorCode.VALIDATION_ERROR.getDefaultMessage(),
                        Collections.singletonMap(paramName, "缺少必填参数 " + paramName)
                ));
    }

    /**
     * 处理 multipart 文件分片缺失异常。
     */
    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingPart(
            MissingServletRequestPartException ex,
            HttpServletRequest request
    ) {
        String partName = ex.getRequestPartName();
        LOGGER.warn(
                "[GlobalExceptionHandler] 缺少上传文件字段，part={}，method={}，uri={}",
                partName,
                safeMethod(request),
                safeUri(request)
        );
        return ResponseEntity.status(ErrorCode.VALIDATION_ERROR.getHttpStatus())
                .body(ApiResponse.error(
                        ErrorCode.VALIDATION_ERROR,
                        ErrorCode.VALIDATION_ERROR.getDefaultMessage(),
                        Collections.singletonMap(partName, "请选择上传文件")
                ));
    }

    /**
     * 处理 JSON 请求体不可读或语法错误（含 10.16 非法数组元素类型）。
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Void>> handleMessageNotReadable(
            HttpMessageNotReadableException ex,
            HttpServletRequest request
    ) {
        LOGGER.warn(
                "[GlobalExceptionHandler] JSON 请求体解析失败，method={}，uri={}，reason={}",
                safeMethod(request),
                safeUri(request),
                ex.getMostSpecificCause() != null ? ex.getMostSpecificCause().getMessage() : ex.getMessage()
        );
        return ResponseEntity.status(ErrorCode.INVALID_JSON.getHttpStatus())
                .body(ApiResponse.error(ErrorCode.INVALID_JSON));
    }

    /**
     * 处理上传文件超出 Spring multipart 大小限制异常。
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<Void>> handleMaxUploadSizeExceeded(
            MaxUploadSizeExceededException ex,
            HttpServletRequest request
    ) {
        LOGGER.warn(
                "[GlobalExceptionHandler] 上传文件大小超限，method={}，uri={}",
                safeMethod(request),
                safeUri(request)
        );
        return ResponseEntity.status(ErrorCode.FILE_TOO_LARGE.getHttpStatus())
                .body(ApiResponse.error(ErrorCode.FILE_TOO_LARGE));
    }

    /**
     * 处理非 multipart 或损坏的上传请求异常。
     */
    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<ApiResponse<Void>> handleMultipartException(
            MultipartException ex,
            HttpServletRequest request
    ) {
        LOGGER.warn(
                "[GlobalExceptionHandler] 文件上传请求格式异常，method={}，uri={}",
                safeMethod(request),
                safeUri(request)
        );
        return ResponseEntity.status(ErrorCode.VALIDATION_ERROR.getHttpStatus())
                .body(ApiResponse.error(ErrorCode.VALIDATION_ERROR, "请使用 multipart/form-data 格式上传文件"));
    }

    /**
     * 处理不支持的请求媒体类型（Content-Type）。
     */
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMediaTypeNotSupported(
            HttpMediaTypeNotSupportedException ex,
            HttpServletRequest request
    ) {
        LOGGER.warn(
                "[GlobalExceptionHandler] 不支持的媒体类型，contentType={}，method={}，uri={}",
                ex.getContentType(),
                safeMethod(request),
                safeUri(request)
        );
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
                .body(ApiResponse.error(ErrorCode.BAD_REQUEST, "不支持的请求内容类型"));
    }

    /**
     * 处理 Service/工具层抛出的非法参数异常，统一覆盖 10.15 分页越界与 10.16 批删非法 ID。
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> handleIllegalArgument(
            IllegalArgumentException ex,
            HttpServletRequest request
    ) {
        String message = (ex.getMessage() == null || ex.getMessage().isBlank())
                ? ErrorCode.VALIDATION_ERROR.getDefaultMessage()
                : ex.getMessage();
        LOGGER.warn(
                "[GlobalExceptionHandler] 非法请求入参，method={}，uri={}，message={}",
                safeMethod(request),
                safeUri(request),
                message
        );
        return ResponseEntity.status(ErrorCode.VALIDATION_ERROR.getHttpStatus())
                .body(ApiResponse.error(ErrorCode.VALIDATION_ERROR, message));
    }

    /**
     * 处理不支持的 HTTP 方法请求。
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException ex,
            HttpServletRequest request
    ) {
        LOGGER.warn(
                "[GlobalExceptionHandler] 不支持的 HTTP 方法，method={}，uri={}",
                ex.getMethod(),
                safeUri(request)
        );
        return ResponseEntity.status(ErrorCode.METHOD_NOT_ALLOWED.getHttpStatus())
                .body(ApiResponse.error(ErrorCode.METHOD_NOT_ALLOWED, "不支持的请求方法：" + ex.getMethod()));
    }

    /**
     * 处理未匹配到任何路由处理器的 404 请求。
     */
    @ExceptionHandler(NoHandlerFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleNoHandlerFound(
            NoHandlerFoundException ex,
            HttpServletRequest request
    ) {
        LOGGER.warn(
                "[GlobalExceptionHandler] 请求接口不存在，method={}，uri={}",
                ex.getHttpMethod(),
                ex.getRequestURL()
        );
        return ResponseEntity.status(ErrorCode.NOT_FOUND.getHttpStatus())
                .body(ApiResponse.error(ErrorCode.NOT_FOUND, "请求的接口不存在"));
    }

    /**
     * 处理数据库唯一索引冲突。
     */
    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<ApiResponse<Void>> handleDuplicateKey(
            DuplicateKeyException ex,
            HttpServletRequest request
    ) {
        LOGGER.warn(
                "[GlobalExceptionHandler] 数据库唯一键冲突，method={}，uri={}",
                safeMethod(request),
                safeUri(request)
        );
        return ResponseEntity.status(ErrorCode.CONFLICT.getHttpStatus())
                .body(ApiResponse.error(ErrorCode.CONFLICT, "数据已存在，请勿重复提交"));
    }

    /**
     * 处理数据库连接不可用、资源故障或瞬时超时（D-01 返回 503，绝不伪装为空结果）。
     */
    @ExceptionHandler({
            CannotGetJdbcConnectionException.class,
            DataAccessResourceFailureException.class,
            TransientDataAccessException.class
    })
    public ResponseEntity<ApiResponse<Void>> handleDatabaseUnavailable(
            DataAccessException ex,
            HttpServletRequest request
    ) {
        LOGGER.error(
                "[GlobalExceptionHandler] 数据库服务瞬时不可用，method={}，uri={}",
                safeMethod(request),
                safeUri(request),
                ex
        );
        return ResponseEntity.status(ErrorCode.SERVICE_UNAVAILABLE.getHttpStatus())
                .body(ApiResponse.error(ErrorCode.SERVICE_UNAVAILABLE));
    }

    /**
     * 处理其余 Spring {@link DataAccessException}（D-01 区分瞬时连接故障 503 与一般数据库错误 500）。
     */
    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<ApiResponse<Void>> handleDataAccessException(
            DataAccessException ex,
            HttpServletRequest request
    ) {
        return handleDatabaseThrowable(ex, request);
    }

    /**
     * 处理未被 Spring 转换的原始 MyBatis {@link PersistenceException} 或 JDBC {@link SQLException}（D-01）。
     */
    @ExceptionHandler({PersistenceException.class, SQLException.class})
    public ResponseEntity<ApiResponse<Void>> handlePersistenceOrSqlException(
            Exception ex,
            HttpServletRequest request
    ) {
        return handleDatabaseThrowable(ex, request);
    }

    /**
     * 兜底处理未预期系统异常，统一返回 500 且隐藏内部实现细节。
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnexpectedException(
            Exception ex,
            HttpServletRequest request
    ) {
        LOGGER.error(
                "[GlobalExceptionHandler] 未捕获系统异常，method={}，uri={}",
                safeMethod(request),
                safeUri(request),
                ex
        );
        return ResponseEntity.status(ErrorCode.INTERNAL_ERROR.getHttpStatus())
                .body(ApiResponse.error(ErrorCode.INTERNAL_ERROR));
    }

    private ResponseEntity<ApiResponse<Void>> buildValidationResponse(
            BindingResult bindingResult,
            HttpServletRequest request
    ) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        if (bindingResult != null) {
            for (FieldError fieldError : bindingResult.getFieldErrors()) {
                fieldErrors.putIfAbsent(fieldError.getField(), fieldError.getDefaultMessage());
            }
            for (ObjectError globalError : bindingResult.getGlobalErrors()) {
                fieldErrors.putIfAbsent(globalError.getObjectName(), globalError.getDefaultMessage());
            }
        }
        LOGGER.warn(
                "[GlobalExceptionHandler] 请求参数校验失败，method={}，uri={}，fields={}",
                safeMethod(request),
                safeUri(request),
                fieldErrors.keySet()
        );
        return ResponseEntity.status(ErrorCode.VALIDATION_ERROR.getHttpStatus())
                .body(ApiResponse.error(
                        ErrorCode.VALIDATION_ERROR,
                        ErrorCode.VALIDATION_ERROR.getDefaultMessage(),
                        fieldErrors.isEmpty() ? null : fieldErrors
                ));
    }

    private ResponseEntity<ApiResponse<Void>> handleDatabaseThrowable(
            Throwable ex,
            HttpServletRequest request
    ) {
        if (isTransientDatabaseFailure(ex)) {
            LOGGER.error(
                    "[GlobalExceptionHandler] 底层数据库连接或超时故障，method={}，uri={}",
                    safeMethod(request),
                    safeUri(request),
                    ex
            );
            return ResponseEntity.status(ErrorCode.SERVICE_UNAVAILABLE.getHttpStatus())
                    .body(ApiResponse.error(ErrorCode.SERVICE_UNAVAILABLE));
        }
        LOGGER.error(
                "[GlobalExceptionHandler] 数据库持久化执行失败，method={}，uri={}",
                safeMethod(request),
                safeUri(request),
                ex
        );
        return ResponseEntity.status(ErrorCode.DATABASE_ERROR.getHttpStatus())
                .body(ApiResponse.error(ErrorCode.DATABASE_ERROR));
    }

    private static boolean isTransientDatabaseFailure(Throwable ex) {
        Throwable cursor = ex;
        int depth = 0;
        while (cursor != null && depth < 16) {
            if (cursor instanceof SQLTransientException
                    || cursor instanceof SQLTimeoutException
                    || cursor instanceof ConnectException) {
                return true;
            }
            cursor = cursor.getCause();
            depth++;
        }
        return false;
    }

    private static String safeMethod(HttpServletRequest request) {
        return request == null ? "UNKNOWN" : request.getMethod();
    }

    private static String safeUri(HttpServletRequest request) {
        return request == null ? "UNKNOWN" : request.getRequestURI();
    }
}
