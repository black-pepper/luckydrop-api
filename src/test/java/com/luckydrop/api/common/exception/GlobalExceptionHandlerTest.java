package com.luckydrop.api.common.exception;

import tools.jackson.databind.json.JsonMapper;
import com.luckydrop.api.security.LoggingAuthenticationEntryPoint;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.AuthenticationServiceException;
import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class GlobalExceptionHandlerTest {
    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();
    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void commonErrorsPreserveMetadataAndOmitUnusedFields() throws Exception {
        var rate = handler.handleDrawEventException(new DrawEventException(ErrorCode.RATE_LIMIT_EXCEEDED, 60));
        assertThat(rate.getStatusCode().value()).isEqualTo(429);
        assertThat(rate.getHeaders().getFirst("Retry-After")).isEqualTo("60");
        assertThat(rate.getHeaders().getCacheControl()).contains("no-store");
        var json = mapper.readTree(mapper.writeValueAsString(rate.getBody()));
        assertThat(json.path("message").asString()).isEqualTo(ErrorCode.RATE_LIMIT_EXCEEDED.getMessage());
        assertThat(json.path("errorCode").asString()).isEqualTo("RATE_LIMIT_EXCEEDED");
        assertThat(json.has("fieldErrors")).isFalse();
        var field = handler.handleDrawEventException(new DrawEventException(ErrorCode.VALIDATION_FAILED, "body", "required"));
        assertThat(mapper.readTree(mapper.writeValueAsString(field.getBody())).path("fieldErrors").path("body").asString()).isEqualTo("required");
        assertThat(mapper.readTree(mapper.writeValueAsString(com.luckydrop.api.common.response.ApiResponse.fail("error"))).has("errorCode")).isFalse();
        var binding = new org.springframework.validation.BeanPropertyBindingResult(new Object(), "request");
        binding.addError(new org.springframework.validation.FieldError("request", "count", "sensitive-rejected-value",
                true, null, null, "sensitive-rejected-value"));
        var bindingResponse = handler.handleBindException(new org.springframework.validation.BindException(binding));
        String bindingJson = mapper.writeValueAsString(bindingResponse.getBody());
        assertThat(bindingResponse.getStatusCode().value()).isEqualTo(400);
        assertThat(bindingJson).doesNotContain("sensitive-rejected-value");
        assertThat(mapper.readTree(bindingJson).has("fieldErrors")).isFalse();
    }

    @Test
    void unexpectedAndAuthenticationErrorsDoNotLogSensitiveInput(CapturedOutput output) throws Exception {
        String secret = "secret-message-invite-jwt-query";
        var result = handler.handleException(new IllegalStateException(secret));
        assertThat(result.getStatusCode().value()).isEqualTo(500);
        var request = new MockHttpServletRequest("GET", "/" + secret);
        request.setQueryString(secret);
        var response = new MockHttpServletResponse();
        new LoggingAuthenticationEntryPoint().commence(request, response, new BadCredentialsException(secret));
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("Cache-Control")).contains("no-store");
        assertThat(mapper.readTree(response.getContentAsString()).path("errorCode").asString()).isEqualTo("UNAUTHORIZED");
        assertThat(output.getAll()).contains("INTERNAL_ERROR", "java.lang.IllegalStateException");
        assertThat(output.getAll()).contains("UNAUTHORIZED", "BadCredentialsException");
        assertThat(output.getAll()).doesNotContain(secret);
    }
    @Test
    void retryableCauseKeepsStatusAndSafeLog(CapturedOutput output) throws Exception {
        var failure = new IllegalStateException("private message", new java.sql.SQLException("private query", "40P01"));
        var result = handler.handleException(failure);
        assertThat(result.getStatusCode().value()).isEqualTo(503);
        assertThat(result.getHeaders().getFirst("Retry-After")).isEqualTo("1");
        assertThat(result.getHeaders().getCacheControl()).contains("no-store");
        var body = mapper.readTree(mapper.writeValueAsString(result.getBody()));
        assertThat(body.path("errorCode").asString()).isEqualTo("RETRYABLE_ERROR");
        assertThat(body.path("message").asString()).isEqualTo(ErrorCode.RETRYABLE_ERROR.getMessage());
        assertThat(output.getAll()).contains("RETRYABLE_ERROR", "java.lang.IllegalStateException");
        assertThat(output.getAll()).doesNotContain("private message", "private query");
    }

    @Test
    void authenticationServerFailureAndExpiredTokenUseCommonSafeResponses(CapturedOutput output) throws Exception {
        var entry = new LoggingAuthenticationEntryPoint();
        var request = new MockHttpServletRequest();
        var unavailable = new MockHttpServletResponse();
        entry.commence(request, unavailable, new AuthenticationServiceException("secret", new IOException("secret")));
        var body = mapper.readTree(unavailable.getContentAsString());
        assertThat(unavailable.getStatus()).isEqualTo(503);
        assertThat(unavailable.getHeader("Retry-After")).isEqualTo("1");
        assertThat(body.path("message").asString()).isEqualTo("인증 서버에 일시적으로 연결할 수 없습니다. 잠시 후 다시 시도해주세요.");
        assertThat(body.path("errorCode").asString()).isEqualTo("RETRYABLE_ERROR");
        assertThat(output.getAll()).contains("RETRYABLE_ERROR", "AuthenticationServiceException");
        assertThat(output.getAll()).doesNotContain("secret");
        var expired = new MockHttpServletResponse();
        entry.commence(request, expired, new BadCredentialsException("expired"));
        assertThat(expired.getStatus()).isEqualTo(401);
        assertThat(mapper.readTree(expired.getContentAsString()).path("errorCode").asString()).isEqualTo("TOKEN_EXPIRED");
    }

}
