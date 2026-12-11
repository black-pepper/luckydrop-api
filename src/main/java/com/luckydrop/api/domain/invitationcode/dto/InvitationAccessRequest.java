package com.luckydrop.api.domain.invitationcode.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

public record InvitationAccessRequest(
        @NotBlank(message = "초대 코드를 입력해주세요.")
        @Schema(description = "콘텐츠 내 초대 코드", example = "INVITE-001") String invitationCode
) {
    @Override
    public String toString() {
        return "InvitationAccessRequest";
    }
}
