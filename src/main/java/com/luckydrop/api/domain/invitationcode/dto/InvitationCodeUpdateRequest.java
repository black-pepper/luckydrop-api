package com.luckydrop.api.domain.invitationcode.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;

@Getter
@NoArgsConstructor
public class InvitationCodeUpdateRequest {

    @NotBlank(message = "초대 이름을 입력해 주세요.")
    private String name;

    @Schema(description = "MESSAGE는 생략 가능하며 입력값을 무시하고 1로 유지한다. DRAW는 필수이며 0 이상이어야 한다. VERSUS는 입력값을 무시하고 0으로 저장한다.")
    private Integer allowedDrawCount;

    @Schema(description = "생략 또는 null로 만료 제한을 해제한다. 새로 지정하는 시각은 미래여야 한다.")
    private OffsetDateTime expiresAt;

    @NotNull(message = "활성화 여부를 입력해 주세요.")
    private Boolean active;
}
