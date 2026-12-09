package com.luckydrop.api.domain.participationhistory.dto;

import com.luckydrop.api.domain.content.entity.Content;

import java.time.OffsetDateTime;

public enum ParticipationContentStatus {
    ACTIVE,
    SCHEDULED,
    ENDED,
    DELETED;

    public static ParticipationContentStatus from(Content content) {
        if (content.isDeleted()) {
            return DELETED;
        }
        OffsetDateTime now = OffsetDateTime.now();
        if (content.isNotStartedAt(now)) {
            return SCHEDULED;
        }
        if (content.hasEndedAt(now)) {
            return ENDED;
        }
        return ACTIVE;
    }
}
