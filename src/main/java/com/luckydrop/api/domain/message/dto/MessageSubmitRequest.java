package com.luckydrop.api.domain.message.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

public record MessageSubmitRequest(
        @NotBlank String invitationCode,
        @NotNull @JsonDeserialize(using = StringOnlyDeserializer.class)
        @Schema(description = "일반 텍스트. Unicode 코드 포인트 1~300개, 공백만 있는 입력은 불가") String body
) {

    public static class StringOnlyDeserializer extends ValueDeserializer<String> {

        @Override
        public String deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.VALUE_STRING)) {
                return context.reportInputMismatch(String.class, "메시지 본문은 문자열이어야 합니다.");
            }
            return parser.getString();
        }
    }

    @Override
    public String toString() {
        return "MessageSubmitRequest";
    }
}
