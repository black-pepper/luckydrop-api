package com.luckydrop.api.domain.message.dto;

import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record MessageSubmitRequest(
        @NotBlank @Schema(description = InvitationCode.CODE_FORMAT) String invitationCode,
        @NotNull
        @Schema(description = "일반 텍스트. Unicode 코드 포인트 1~300개, 공백만 있는 입력은 불가") String body
) {

    @Override
    public String toString() {
        return "MessageSubmitRequest";
    }
}
