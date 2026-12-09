package com.luckydrop.api.domain.content.dto;

import com.luckydrop.api.common.StrictJson;
import com.luckydrop.api.domain.content.entity.ContentType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;
import tools.jackson.databind.annotation.JsonDeserialize;

import java.time.OffsetDateTime;

@Getter
@NoArgsConstructor
public class ManagerContentCreateRequest {

    @NotNull(message = "콘텐츠 타입을 입력해주세요.")
    @Schema(allowableValues = {"DRAW", "MESSAGE"})
    private ContentType type;

    @NotBlank(message = "콘텐츠 제목을 입력해주세요.")
    @JsonDeserialize(using = StrictJson.Text.class)
    private String title;

    @JsonDeserialize(using = StrictJson.Text.class)
    private String description;

    @JsonDeserialize(using = StrictJson.Timestamp.class)
    private OffsetDateTime startAt;

    @JsonDeserialize(using = StrictJson.Timestamp.class)
    private OffsetDateTime endAt;
}
