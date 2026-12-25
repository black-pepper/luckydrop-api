package com.luckydrop.api.domain.versus.dto;

import com.luckydrop.api.domain.versus.entity.VersusRules.Action;
import com.luckydrop.api.domain.versus.entity.VersusRules.Mode;
import com.luckydrop.api.domain.versus.entity.VersusRules.Side;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.util.List;
import java.util.UUID;

public final class VersusRequest {
    private VersusRequest() {
    }

    public record Question(String question, String a, String b) {
    }

    public record CreateConfig(@NotNull Mode mode,
                               @Schema(description = "WORLD_CUP을 생성할 때 필요한 후보 이름")
                               List<String> candidates) {
    }

    public record ConfigUpdate(@NotNull @PositiveOrZero Long expectedControlVersion,
                               @NotNull Mode mode,
                               @Schema(description = "BALANCE의 질문과 좌우 선택지")
                               List<Question> questions,
                               @Schema(description = "WORLD_CUP의 후보 이름")
                               List<String> candidates) {
    }

    public record Control(@NotNull Action action, @NotNull @PositiveOrZero Long expectedControlVersion,
                          @Schema(description = "CLOSE와 NEXT에 필요한 현재 대결 코드") UUID matchCode) {
    }

    public record Vote(@Schema(description = "A 또는 B. null은 선택 취소") Side side,
                       @NotNull @PositiveOrZero Long expectedVoteVersion, @NotNull UUID requestId) {
    }

    public record Chat(@NotBlank String body, @NotNull UUID requestId) {
    }

    public record ChatSettings(@NotNull Boolean enabled, @NotNull @PositiveOrZero Long expectedControlVersion) {
    }

    public record HideChat(@NotNull Boolean hidden) {
    }
}
