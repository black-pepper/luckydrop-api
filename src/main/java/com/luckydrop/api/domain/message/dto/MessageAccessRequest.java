package com.luckydrop.api.domain.message.dto;

import jakarta.validation.constraints.NotBlank;

public record MessageAccessRequest(@NotBlank String invitationCode) {

    @Override
    public String toString() {
        return "MessageAccessRequest";
    }
}
