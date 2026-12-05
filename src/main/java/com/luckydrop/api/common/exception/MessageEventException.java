package com.luckydrop.api.common.exception;

import java.util.Map;

public class MessageEventException extends DrawEventException {
    public MessageEventException(ErrorCode errorCode) {
        super(errorCode);
    }

    public MessageEventException(ErrorCode errorCode, String field, String message) {
        super(errorCode, null, Map.of(field, message));
    }
}
