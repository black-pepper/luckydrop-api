package com.luckydrop.api.common.exception;

import com.luckydrop.api.common.response.ApiResponse;
import lombok.extern.slf4j.Slf4j;
import jakarta.validation.ConstraintViolation;
import org.springframework.validation.FieldError;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(DrawEventException.class)
    public ResponseEntity<ApiResponse<Void>> handleDrawEventException(DrawEventException e) {
        log.warn("Request failed: code={}, trace={}", e.getErrorCode(), SafeExceptionLog.describe(e));
        ResponseEntity.BodyBuilder response = ResponseEntity.status(e.getErrorCode().getStatus())
                .cacheControl(CacheControl.noStore());
        if (e.getRetryAfterSeconds() != null) {
            response.header(HttpHeaders.RETRY_AFTER, e.getRetryAfterSeconds().toString());
        }
        return response.body(ApiResponse.fail(e.getErrorCode(), e.getResponseMessage(), e.getFieldErrors()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidationException(MethodArgumentNotValidException e) {
        return bindingFailure(e);
    }

    @ExceptionHandler(BindException.class)
    public ResponseEntity<ApiResponse<Void>> handleBindException(BindException e) {
        return bindingFailure(e);
    }

    private ResponseEntity<ApiResponse<Void>> bindingFailure(BindException e) {
        Map<String, String> errors = new LinkedHashMap<>();
        e.getBindingResult().getFieldErrors().forEach(error -> {
            String message = safeValidationMessage(error);
            if (message != null) errors.putIfAbsent(error.getField(), message);
        });
        String message = errors.values().stream().findFirst().orElse(ErrorCode.VALIDATION_FAILED.getMessage());
        return ResponseEntity.badRequest().cacheControl(CacheControl.noStore())
                .body(ApiResponse.fail(ErrorCode.VALIDATION_FAILED, message, errors.isEmpty() ? null : errors));
    }

    private String safeValidationMessage(FieldError error) {
        if (error.isBindingFailure() || !error.contains(ConstraintViolation.class)) return null;
        ConstraintViolation<?> violation = error.unwrap(ConstraintViolation.class);
        String template = violation.getMessageTemplate();
        String message = error.getDefaultMessage();
        if (violation.getConstraintDescriptor().getAnnotation().annotationType().getName().startsWith("jakarta.validation.constraints.")
                && message != null && (template.equals(message)
                && !template.contains("{") && !template.contains("$")
                || template.startsWith("{jakarta.validation.constraints.") && template.endsWith(".message}"))) {
            return message;
        }
        return null;
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<ApiResponse<Void>> handleMalformedRequest(Exception e) {
        return failure(ErrorCode.VALIDATION_FAILED, null, null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleException(Exception e) {
        if (isRetryable(e)) {
            log.error("Request failed: code={}, trace={}", ErrorCode.RETRYABLE_ERROR, SafeExceptionLog.describe(e));
            return failure(ErrorCode.RETRYABLE_ERROR, 1L, null);
        }
        log.error("Request failed: code={}, trace={}", ErrorCode.INTERNAL_ERROR, SafeExceptionLog.describe(e));
        return failure(ErrorCode.INTERNAL_ERROR, null, null);
    }

    private ResponseEntity<ApiResponse<Void>> failure(ErrorCode code, Long retryAfter, Map<String, String> errors) {
        ResponseEntity.BodyBuilder response = ResponseEntity.status(code.getStatus()).cacheControl(CacheControl.noStore());
        if (retryAfter != null) response.header(HttpHeaders.RETRY_AFTER, retryAfter.toString());
        return response.body(ApiResponse.fail(code, errors));
    }

    private boolean isRetryable(Exception failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof PessimisticLockingFailureException || cause instanceof QueryTimeoutException) return true;
            if (cause instanceof SQLException sql && sql.getSQLState() != null) {
                switch (sql.getSQLState()) {
                    case "40P01", "40001", "55P03" -> { return true; }
                    default -> { }
                }
            }
        }
        return false;
    }
}
