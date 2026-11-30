package com.luckydrop.api.domain.invitationcode.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;

@Getter
@NoArgsConstructor
public class InvitationCodeUpdateRequest {

    private String name;

    @Schema(description = "DRAW/QUIZ에서는 필수. MESSAGEBOX에서는 기존 횟수를 유지한다.")
    @PositiveOrZero(message = "허용 추첨 횟수는 0 이상이어야 합니다.")
    private Integer allowedDrawCount;

    @Schema(description = "MESSAGEBOX에서는 기존 만료 시각을 유지한다.")
    private OffsetDateTime expiresAt;

    @NotNull(message = "활성화 여부를 입력해 주세요.")
    private Boolean active;
}
