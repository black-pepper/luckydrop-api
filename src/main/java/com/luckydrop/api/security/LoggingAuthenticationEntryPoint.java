package com.luckydrop.api.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.common.exception.SafeExceptionLog;
import com.luckydrop.api.common.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Slf4j
public class LoggingAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private final boolean logFailure;

    public LoggingAuthenticationEntryPoint() {
        this(true);
    }

    public LoggingAuthenticationEntryPoint(boolean logFailure) {
        this.logFailure = logFailure;
    }

    @Override
    public void commence(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException authException
    ) throws IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        boolean isIoFailure = authException instanceof AuthenticationServiceException
                && hasCause(authException, IOException.class);

        if (isIoFailure) {
            log.error("Authentication failed: code={}, trace={}", ErrorCode.RETRYABLE_ERROR, SafeExceptionLog.describe(authException));
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            response.setHeader(HttpHeaders.RETRY_AFTER, "1");
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(OBJECT_MAPPER.writeValueAsString(
                    ApiResponse.fail(ErrorCode.RETRYABLE_ERROR, "인증 서버에 일시적으로 연결할 수 없습니다. 잠시 후 다시 시도해주세요.", null)));
            return;
        }

        if (hasMessageContaining(authException, "expired")) {
            if (logFailure) {
                log.warn("Authentication failed: code={}, trace={}", ErrorCode.TOKEN_EXPIRED, SafeExceptionLog.describe(authException));
            }
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(OBJECT_MAPPER.writeValueAsString(
                    ApiResponse.fail(ErrorCode.TOKEN_EXPIRED)));
            return;
        }

        if (logFailure) {
            log.warn("Authentication failed: code={}, trace={}", ErrorCode.UNAUTHORIZED, SafeExceptionLog.describe(authException));
        }

        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(OBJECT_MAPPER.writeValueAsString(
                ApiResponse.fail(ErrorCode.UNAUTHORIZED)));
    }

    private static boolean hasCause(Throwable throwable, Class<? extends Throwable> type) {
        for (Throwable cause = throwable.getCause(); cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasMessageContaining(Throwable throwable, String keyword) {
        for (Throwable t = throwable; t != null; t = t.getCause()) {
            if (t.getMessage() != null && t.getMessage().contains(keyword)) {
                return true;
            }
        }
        return false;
    }
}
