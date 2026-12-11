package com.luckydrop.api.domain.message.dto;

import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

public record MessageResetRequest(
        @NotBlank @Schema(description = InvitationCode.CODE_FORMAT) String invitationCode,
        @NotNull @Positive Long messageId
) {

    @Override
    public String toString() {
        return "MessageResetRequest";
    }
}
