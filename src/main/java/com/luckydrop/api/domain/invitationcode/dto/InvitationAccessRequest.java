package com.luckydrop.api.domain.invitationcode.dto;

import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;

public record InvitationAccessRequest(
        @NotBlank(message = "초대 코드를 입력해주세요.")
        @Schema(description = InvitationCode.CODE_FORMAT, example = "INVITE-001") String invitationCode
) {
    @Override
    public String toString() {
        return "InvitationAccessRequest";
    }
}
