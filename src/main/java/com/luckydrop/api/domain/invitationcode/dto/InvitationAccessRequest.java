package com.luckydrop.api.domain.invitationcode.dto;

import com.luckydrop.api.common.StrictJson;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import tools.jackson.databind.annotation.JsonDeserialize;

public record InvitationAccessRequest(
        @NotBlank(message = "초대 코드를 입력해주세요.")
        @Schema(description = "콘텐츠 내 초대 코드", example = "INVITE-001") @JsonDeserialize(using = StrictJson.Text.class) String invitationCode
) {
    @Override
    public String toString() {
        return "InvitationAccessRequest";
    }
}
