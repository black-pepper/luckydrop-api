package com.luckydrop.api.domain.message.dto;

import com.luckydrop.api.common.StrictJson;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import tools.jackson.databind.annotation.JsonDeserialize;

public record MessageResetRequest(@NotBlank @JsonDeserialize(using = StrictJson.Text.class) String invitationCode, @NotNull @Positive @JsonDeserialize(using = StrictJson.Id.class) Long messageId) {

    @Override
    public String toString() {
        return "MessageResetRequest";
    }
}
