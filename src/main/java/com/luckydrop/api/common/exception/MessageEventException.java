package com.luckydrop.api.common.exception;

import java.util.Map;

public class MessageEventException extends DrawEventException {

    private final Map<String, String> fieldErrors;

    public MessageEventException(ErrorCode errorCode) {
        super(errorCode);
        this.fieldErrors = null;
    }

    public MessageEventException(ErrorCode errorCode, String field, String message) {
        super(errorCode);
        this.fieldErrors = Map.of(field, message);
    }

    public Map<String, String> getFieldErrors() {
        return fieldErrors;
    }
}
