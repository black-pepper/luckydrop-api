package com.luckydrop.api.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.common.exception.MessageApiRequest;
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
        boolean messageApi = MessageApiRequest.matches(request);
        if (messageApi) {
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        }
        boolean isIoFailure = authException instanceof AuthenticationServiceException
                && hasCause(authException, IOException.class);

        if (isIoFailure) {
            log.error("JWKS retrieval failed. method={}, uri={}",
                    request.getMethod(),
                    request.getRequestURI(),
                    authException);
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            if (messageApi) {
                response.setHeader(HttpHeaders.RETRY_AFTER, "1");
            }
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(OBJECT_MAPPER.writeValueAsString(
                    messageApi ? ApiResponse.fail(ErrorCode.MESSAGE_RETRYABLE)
                            : ApiResponse.fail("인증 서버에 일시적으로 연결할 수 없습니다. 잠시 후 다시 시도해주세요.")));
            return;
        }

        if (hasMessageContaining(authException, "expired")) {
            if (logFailure) {
                log.warn("Token expired. method={}, uri={}",
                        request.getMethod(),
                        request.getRequestURI());
            }
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(OBJECT_MAPPER.writeValueAsString(
                    messageApi ? ApiResponse.fail(ErrorCode.TOKEN_EXPIRED) : ApiResponse.fail(ErrorCode.TOKEN_EXPIRED.getMessage())));
            return;
        }

        if (logFailure) {
            log.warn("Authentication failed. method={}, uri={}",
                    request.getMethod(),
                    request.getRequestURI());
        }

        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(OBJECT_MAPPER.writeValueAsString(
                messageApi ? ApiResponse.fail(ErrorCode.UNAUTHORIZED) : ApiResponse.fail("인증 정보가 없습니다.")));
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
