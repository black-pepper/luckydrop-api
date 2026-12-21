package com.luckydrop.api.domain.content.dto;

import com.luckydrop.api.domain.content.entity.ContentType;
import com.luckydrop.api.domain.versus.dto.VersusRequest;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;

@Getter
@NoArgsConstructor
public class ManagerContentCreateRequest {

    @NotNull(message = "콘텐츠 타입을 입력해주세요.")
    @Schema(allowableValues = {"DRAW", "MESSAGE", "VERSUS"})
    private ContentType type;

    @NotBlank(message = "콘텐츠 제목을 입력해주세요.")
    private String title;

    private String description;

    private OffsetDateTime startAt;

    private OffsetDateTime endAt;

    @Valid
    @Schema(description = "VERSUS 콘텐츠 생성 시 필요한 모드와 게임 구성")
    private VersusRequest.Config detail;
}
