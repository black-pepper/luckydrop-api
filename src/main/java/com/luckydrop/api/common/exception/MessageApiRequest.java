package com.luckydrop.api.common.exception;

import jakarta.servlet.http.HttpServletRequest;

import java.util.regex.Pattern;

public final class MessageApiRequest {

    private static final Pattern ROUTES = Pattern.compile(
            "/api/(?:draw/contents/[^/]+/(?:message-access|my-message(?:/reset)?)"
            + "|manage/contents/[^/]+/(?:message-summary|message-draws|messages(?:/[^/]+)?))/?");

    private MessageApiRequest() {
    }

    public static boolean matches(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return ROUTES.matcher(path).matches();
    }
}
