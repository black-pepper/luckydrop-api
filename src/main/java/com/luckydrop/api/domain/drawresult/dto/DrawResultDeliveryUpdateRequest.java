package com.luckydrop.api.domain.drawresult.dto;

import com.luckydrop.api.common.StrictJson;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;
import tools.jackson.databind.annotation.JsonDeserialize;

@Getter
@NoArgsConstructor
public class DrawResultDeliveryUpdateRequest {

    @NotNull
    @JsonDeserialize(using = StrictJson.Flag.class)
    private Boolean delivered;
}
