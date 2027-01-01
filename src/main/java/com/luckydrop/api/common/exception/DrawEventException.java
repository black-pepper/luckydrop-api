package com.luckydrop.api.common.exception;

import java.util.Map;

public class DrawEventException extends RuntimeException {

    private final ErrorCode errorCode;
    private final Long retryAfterSeconds;
    private final Map<String, String> fieldErrors;

    public DrawEventException(ErrorCode errorCode) {
        this(errorCode, null);
    }

    public DrawEventException(ErrorCode errorCode, String field, String message) {
        this(errorCode, null, Map.of(field, message));
    }

    public DrawEventException(ErrorCode errorCode, long retryAfterSeconds) {
        this(errorCode, Long.valueOf(retryAfterSeconds));
    }

    public DrawEventException(ErrorCode errorCode, long retryAfterSeconds, String field, String message) {
        this(errorCode, retryAfterSeconds, Map.of(field, message));
    }

    public DrawEventException(ErrorCode errorCode, Long retryAfterSeconds) {
        this(errorCode, retryAfterSeconds, null);
    }

    protected DrawEventException(ErrorCode errorCode, Long retryAfterSeconds, Map<String, String> fieldErrors) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
        this.retryAfterSeconds = retryAfterSeconds;
        this.fieldErrors = fieldErrors;
    }

    public String getResponseMessage() {
        return errorCode.getMessage();
    }

    public Map<String, String> getFieldErrors() {
        return fieldErrors;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    public Long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
