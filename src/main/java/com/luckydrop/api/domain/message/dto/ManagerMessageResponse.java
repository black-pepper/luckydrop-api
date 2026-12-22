package com.luckydrop.api.domain.message.dto;

import com.luckydrop.api.domain.message.entity.Message;

import java.time.OffsetDateTime;

public record ManagerMessageResponse(Long messageId, String body, OffsetDateTime drawnAt, boolean drawn) {

    public ManagerMessageResponse(Message message) {
        this(message.getId(), message.getBody(), message.getDrawnAt(), message.getDrawnAt() != null);
    }
}
