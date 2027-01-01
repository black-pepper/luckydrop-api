package com.luckydrop.api.domain.invitationcode.dto;

import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;

@Getter
@NoArgsConstructor
public class InvitationCodeCreateRequest {

    @NotBlank(message = "초대 코드를 입력해 주세요.")
    @Schema(description = InvitationCode.CODE_FORMAT)
    private String code;

    @NotBlank(message = "초대 이름을 입력해 주세요.")
    private String name;

    @Schema(description = "MESSAGE는 생략 가능하며 입력값을 무시하고 1로 저장한다. DRAW는 필수이며 0 이상이어야 한다. VERSUS는 입력값을 무시하고 0으로 저장한다.")
    private Integer allowedDrawCount;

    private OffsetDateTime expiresAt;
}
