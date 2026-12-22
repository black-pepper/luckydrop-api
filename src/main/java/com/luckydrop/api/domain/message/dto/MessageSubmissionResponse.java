package com.luckydrop.api.domain.message.dto;

public record MessageSubmissionResponse(boolean submitted, boolean canRewrite, Long messageId) {
}
