package com.luckydrop.api.common.exception;

import java.util.Map;

public class FieldValidationException extends DrawEventException {
    private final String responseMessage;

    public FieldValidationException(String field, String message) {
        super(ErrorCode.VALIDATION_FAILED, null, Map.of(field, message));
        this.responseMessage = message;
    }

    @Override
    public String getResponseMessage() {
        return responseMessage;
    }
}
