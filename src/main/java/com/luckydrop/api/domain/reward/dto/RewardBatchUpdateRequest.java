package com.luckydrop.api.domain.reward.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.util.List;

@Getter
@NoArgsConstructor
public class RewardBatchUpdateRequest {

    @NotEmpty(message = "보상 목록을 입력해 주세요.")
    private List<@NotNull @Valid RewardBatchUpdateItem> rewards;
}
