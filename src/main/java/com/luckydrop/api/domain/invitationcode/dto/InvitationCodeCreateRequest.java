package com.luckydrop.api.domain.invitationcode.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;

@Getter
@NoArgsConstructor
public class InvitationCodeCreateRequest {

    @NotBlank(message = "콘텐츠 코드를 입력해 주세요.")
    private String contentCode;

    @NotBlank(message = "초대 코드를 입력해 주세요.")
    @Size(max = 100, message = "초대 코드는 100자 이하여야 합니다.")
    private String code;

    private String name;

    @Schema(description = "MESSAGEBOX는 생략 가능하며 입력값을 무시하고 1로 저장한다. DRAW/QUIZ는 필수이며 0 이상이어야 한다.")
    private Integer allowedDrawCount;

    private OffsetDateTime expiresAt;
}
