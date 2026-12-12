package com.luckydrop.api.domain.user.dto;

import com.luckydrop.api.domain.user.entity.User;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.util.StringUtils;

import java.time.OffsetDateTime;

public record UserInfo(
        @Schema(nullable = true, description = "저장된 이름 또는 미설정 시 JWT 기본 이름") String name,
        OffsetDateTime createdAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "저장된 이름에 유효한 텍스트가 있는지 여부") boolean profileCompleted
) {

    public static UserInfo from(User user) {
        return from(user, null);
    }

    public static UserInfo from(User user, String suggestedName) {
        boolean completed = StringUtils.hasText(user.getName());
        return new UserInfo(completed ? user.getName() : suggestedName, user.getCreatedAt(), completed);
    }
}
