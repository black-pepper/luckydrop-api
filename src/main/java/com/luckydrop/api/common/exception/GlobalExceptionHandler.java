package com.luckydrop.api.common.exception;

import com.luckydrop.api.common.response.ApiResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {
    @ExceptionHandler(DrawEventException.class)
    public ResponseEntity<ApiResponse<Void>> handleDrawEventException(DrawEventException e) {
        log.warn("Request failed: code={}, type={}", e.getErrorCode(), e.getClass().getName());
        ResponseEntity.BodyBuilder response = ResponseEntity.status(e.getErrorCode().getStatus())
                .contentType(MediaType.APPLICATION_JSON).cacheControl(CacheControl.noStore());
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
        e.getFieldErrors().forEach(error -> addFieldError(errors, error));
        return validationFailure(errors);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ApiResponse<Void>> handleMethodValidation(HandlerMethodValidationException e) {
        if (e.isForReturnValue()) {
            return handleException(e);
        }
        Map<String, String> errors = new LinkedHashMap<>();
        for (var result : e.getParameterValidationResults()) {
            if (result instanceof ParameterErrors beanErrors) {
                beanErrors.getFieldErrors().forEach(error -> addFieldError(errors, error));
            } else {
                String field = result.getMethodParameter().getParameterName();
                if (field != null) {
                    errors.putIfAbsent(field, ErrorCode.VALIDATION_FAILED.getMessage());
                }
            }
        }
        return validationFailure(errors);
    }

    private void addFieldError(Map<String, String> errors, FieldError error) {
        if (!error.isBindingFailure() && error.getDefaultMessage() != null) {
            errors.putIfAbsent(error.getField(), error.getDefaultMessage());
        }
    }

    private ResponseEntity<ApiResponse<Void>> validationFailure(Map<String, String> errors) {
        String message = errors.values().stream().findFirst().orElse(ErrorCode.VALIDATION_FAILED.getMessage());
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON).cacheControl(CacheControl.noStore())
                .body(ApiResponse.fail(ErrorCode.VALIDATION_FAILED, message, errors.isEmpty() ? null : errors));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class, MissingRequestHeaderException.class})
    public ResponseEntity<ApiResponse<Void>> handleMalformedRequest(Exception e) {
        return failure(ErrorCode.VALIDATION_FAILED, null, null);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Void> handleNoResource() {
        return ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build();
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleException(Exception e) {
        if (isRetryable(e)) {
            log.error("Request failed: code={}, type={}", ErrorCode.RETRYABLE_ERROR, e.getClass().getName());
            return failure(ErrorCode.RETRYABLE_ERROR, 1L, null);
        }
        log.error("Request failed: code={}, type={}", ErrorCode.INTERNAL_ERROR, e.getClass().getName());
        return failure(ErrorCode.INTERNAL_ERROR, null, null);
    }

    private ResponseEntity<ApiResponse<Void>> failure(ErrorCode code, Long retryAfter, Map<String, String> errors) {
        ResponseEntity.BodyBuilder response = ResponseEntity.status(code.getStatus()).contentType(MediaType.APPLICATION_JSON).cacheControl(CacheControl.noStore());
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
