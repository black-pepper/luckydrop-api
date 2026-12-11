package com.luckydrop.api.domain.message.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record MessageResetRequest(@NotBlank String invitationCode, @NotNull @Positive Long messageId) {

    @Override
    public String toString() {
        return "MessageResetRequest";
    }
}
