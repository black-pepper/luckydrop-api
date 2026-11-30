package com.luckydrop.api.common.exception;

import com.luckydrop.api.common.response.ApiResponse;
import com.luckydrop.api.domain.content.dto.ManagerContentCreateRequest;
import com.luckydrop.api.domain.content.dto.ManagerContentUpdateRequest;
import com.luckydrop.api.domain.content.entity.ContentType;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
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
    public ResponseEntity<ApiResponse<Void>> handleDrawEventException(
            DrawEventException e, HttpServletRequest request) {
        log.warn("DrawEventException: {}", e.getMessage());
        ErrorCode errorCode = e.getErrorCode();
        if (e instanceof MessageEventException messageException) {
            return messageFailure(errorCode, e.getRetryAfterSeconds(), messageException.getFieldErrors());
        }
        if (MessageApiRequest.matches(request)) {
            return messageFailure(errorCode, e.getRetryAfterSeconds());
        }
        ResponseEntity.BodyBuilder response = ResponseEntity.status(errorCode.getStatus());
        if (e.getRetryAfterSeconds() != null) {
            response.header(HttpHeaders.RETRY_AFTER, e.getRetryAfterSeconds().toString());
        }
        return response.body(ApiResponse.fail(errorCode.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidationException(
            MethodArgumentNotValidException e, HttpServletRequest request) {
        Object target = e.getBindingResult().getTarget();
        if (MessageApiRequest.matches(request)
                || (target instanceof ManagerContentCreateRequest create && create.getType() == ContentType.MESSAGEBOX)
                || (target instanceof ManagerContentUpdateRequest update && update.getType() == ContentType.MESSAGEBOX)) {
            Map<String, String> fieldErrors = new LinkedHashMap<>();
            e.getBindingResult().getFieldErrors().forEach(error ->
                    fieldErrors.putIfAbsent(error.getField(), error.getDefaultMessage()));
            return messageFailure(ErrorCode.VALIDATION_FAILED, null, fieldErrors.isEmpty() ? null : fieldErrors);
        }
        String message = e.getBindingResult().getAllErrors().get(0).getDefaultMessage();
        return ResponseEntity.badRequest().body(ApiResponse.fail(message));
    }

    @ExceptionHandler(BindException.class)
    public ResponseEntity<ApiResponse<Void>> handleBindException(BindException e, HttpServletRequest request) {
        if (MessageApiRequest.matches(request)) {
            return messageFailure(ErrorCode.VALIDATION_FAILED, null);
        }
        String message = e.getBindingResult().getAllErrors().stream()
                .findFirst()
                .map(error -> error.getDefaultMessage() != null ? error.getDefaultMessage() : error.toString())
                .orElse("잘못된 요청입니다.");
        return ResponseEntity.badRequest().body(ApiResponse.fail(message));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleException(Exception e, HttpServletRequest request) {
        if (MessageApiRequest.matches(request)) {
            if (e instanceof HttpMessageNotReadableException || e instanceof MethodArgumentTypeMismatchException) {
                return messageFailure(ErrorCode.VALIDATION_FAILED, null);
            }
            if (isRetryable(e)) {
                return messageFailure(ErrorCode.MESSAGE_RETRYABLE, 1L);
            }
            // Binding and persistence exceptions may include submitted values.
            log.error("Unexpected message API error: {}", e.getClass().getSimpleName());
            return messageFailure(ErrorCode.INTERNAL_ERROR, null);
        }
        log.error("Unexpected error", e);
        return ResponseEntity
                .status(500)
                .body(ApiResponse.fail(ErrorCode.INTERNAL_ERROR.getMessage()));
    }

    private ResponseEntity<ApiResponse<Void>> messageFailure(ErrorCode errorCode, Long retryAfterSeconds) {
        return messageFailure(errorCode, retryAfterSeconds, null);
    }

    private ResponseEntity<ApiResponse<Void>> messageFailure(
            ErrorCode errorCode, Long retryAfterSeconds, Map<String, String> fieldErrors) {
        ResponseEntity.BodyBuilder response = ResponseEntity.status(errorCode.getStatus())
                .cacheControl(CacheControl.noStore());
        if (retryAfterSeconds != null) {
            response.header(HttpHeaders.RETRY_AFTER, retryAfterSeconds.toString());
        }
        return response.body(ApiResponse.fail(errorCode, fieldErrors));
    }

    private boolean isRetryable(Exception failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof PessimisticLockingFailureException || cause instanceof QueryTimeoutException) {
                return true;
            }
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
