package com.luckydrop.api.domain.invitationcode.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;

@Getter
@NoArgsConstructor
public class InvitationCodeUpdateRequest {

    private String name;

    @Schema(description = "MESSAGEBOX는 생략 가능하며 입력값을 무시하고 1로 유지한다. DRAW/QUIZ는 필수이며 0 이상이어야 한다.")
    private Integer allowedDrawCount;

    @Schema(description = "MESSAGEBOX에서는 기존 만료 시각을 유지한다.")
    private OffsetDateTime expiresAt;

    @NotNull(message = "활성화 여부를 입력해 주세요.")
    private Boolean active;
}
