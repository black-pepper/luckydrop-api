package com.luckydrop.api.domain.reward.dto;

import com.luckydrop.api.common.StrictJson;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import tools.jackson.databind.annotation.JsonDeserialize;

@ValidRewardMode
@Getter
@NoArgsConstructor
public class RewardBatchUpdateItem implements RewardModeValidatable {

    @NotNull(message = "보상 ID를 입력해 주세요.")
    @JsonDeserialize(using = StrictJson.Id.class)
    private Long rewardId;

    @NotBlank(message = "보상 이름을 입력해 주세요.")
    @Size(max = 200, message = "보상 이름은 200자 이하여야 합니다.")
    @JsonDeserialize(using = StrictJson.Text.class)
    private String name;

    @JsonDeserialize(using = StrictJson.Text.class)
    private String description;

    @Positive(message = "가중치는 1 이상이어야 합니다.")
    @JsonDeserialize(using = StrictJson.Count.class)
    private Integer weight;

    @PositiveOrZero(message = "풀 개수는 0 이상이어야 합니다.")
    @JsonDeserialize(using = StrictJson.Count.class)
    private Integer poolCount;

    @PositiveOrZero(message = "재고는 0 이상이어야 합니다.")
    @JsonDeserialize(using = StrictJson.Count.class)
    private Integer stock;

    @Size(max = 500, message = "이미지 URL은 500자 이하여야 합니다.")
    @JsonDeserialize(using = StrictJson.Text.class)
    private String imageUrl;

    @JsonDeserialize(using = StrictJson.Flag.class)
    private Boolean allowDuplicateReward;

    @NotNull(message = "활성화 여부를 입력해 주세요.")
    @JsonDeserialize(using = StrictJson.Flag.class)
    private Boolean active;
}
