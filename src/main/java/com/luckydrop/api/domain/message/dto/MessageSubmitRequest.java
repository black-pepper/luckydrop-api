package com.luckydrop.api.domain.message.dto;

import com.luckydrop.api.common.StrictJson;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import tools.jackson.databind.annotation.JsonDeserialize;

public record MessageSubmitRequest(
        @NotBlank @JsonDeserialize(using = StrictJson.Text.class) String invitationCode,
        @NotNull
        @Schema(description = "일반 텍스트. Unicode 코드 포인트 1~300개, 공백만 있는 입력은 불가") @JsonDeserialize(using = StrictJson.Text.class) String body
) {

    @Override
    public String toString() {
        return "MessageSubmitRequest";
    }
}
