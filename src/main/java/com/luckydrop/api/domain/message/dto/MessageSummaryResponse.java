package com.luckydrop.api.domain.message.dto;

import com.luckydrop.api.domain.message.entity.SubmissionStatus;

import java.time.OffsetDateTime;

public record MessageSummaryResponse(
        long receivedCount,
        long unopenedCount,
        SubmissionStatus submissionStatus,
        OffsetDateTime endAt,
        DrawState drawState
) {
    public enum DrawState {
        NOT_STARTED, EMPTY, ALL_OPENED, AVAILABLE
    }
}
