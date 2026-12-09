package com.luckydrop.api.domain.content.dto;

import com.luckydrop.api.common.StrictJson;
import jakarta.validation.constraints.NotBlank;
import lombok.Getter;
import lombok.NoArgsConstructor;
import tools.jackson.databind.annotation.JsonDeserialize;

import java.time.OffsetDateTime;

@Getter
@NoArgsConstructor
public class ManagerContentUpdateRequest {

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
