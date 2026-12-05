package com.luckydrop.api.common.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.luckydrop.api.common.exception.ErrorCode;
import lombok.Getter;

import java.util.Map;

@Getter
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ApiResponse<T> {

    private final boolean success;
    private final T data;
    private final String message;

    private final ErrorCode errorCode;
    private final Map<String, String> fieldErrors;

    private ApiResponse(boolean success, T data, String message, ErrorCode errorCode, Map<String, String> fieldErrors) {
        this.success = success;
        this.data = data;
        this.message = message;
        this.errorCode = errorCode;
        this.fieldErrors = fieldErrors;
    }

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(true, data, null, null, null);
    }

    public static <T> ApiResponse<T> fail(ErrorCode errorCode) {
        return fail(errorCode, null);
    }

    public static <T> ApiResponse<T> fail(ErrorCode errorCode, Map<String, String> fieldErrors) {
        return fail(errorCode, errorCode.getMessage(), fieldErrors);
    }

    public static <T> ApiResponse<T> fail(ErrorCode errorCode, String message, Map<String, String> fieldErrors) {
        return new ApiResponse<>(false, null, message, errorCode, fieldErrors);
    }

    public static <T> ApiResponse<T> fail(String message) {
        return new ApiResponse<>(false, null, message, null, null);
    }
}
