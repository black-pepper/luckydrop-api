package com.luckydrop.api.domain.message.entity;

import com.luckydrop.api.domain.content.entity.Content;

import java.time.OffsetDateTime;

public enum SubmissionStatus {
    SCHEDULED, OPEN, CLOSED;

    public static SubmissionStatus at(Content content, OffsetDateTime now) {
        if (content.isNotStartedAt(now)) {
            return SCHEDULED;
        }
        if (content.hasEndedAt(now)) {
            return CLOSED;
        }
        return OPEN;
    }
}
