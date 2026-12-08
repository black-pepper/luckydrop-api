package com.luckydrop.api.domain.message.entity;

import com.luckydrop.api.domain.content.entity.Content;

import java.time.OffsetDateTime;

public enum SubmissionStatus {
    SCHEDULED, OPEN, CLOSED;

    public static SubmissionStatus at(Content content, OffsetDateTime now) {
        if (content.getStartAt() != null && now.isBefore(content.getStartAt())) {
            return SCHEDULED;
        }
        if (content.getEndAt() != null && !now.isBefore(content.getEndAt())) {
            return CLOSED;
        }
        return OPEN;
    }
}
