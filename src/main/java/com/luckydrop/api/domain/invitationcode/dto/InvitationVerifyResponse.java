package com.luckydrop.api.domain.invitationcode.dto;

import com.luckydrop.api.domain.content.entity.ContentType;
import com.luckydrop.api.domain.message.dto.MessageSubmissionResponse;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(oneOf = {InvitationVerifyResponse.Draw.class, InvitationVerifyResponse.Message.class},
        discriminatorProperty = "type", discriminatorMapping = {
                @DiscriminatorMapping(value = "DRAW", schema = InvitationVerifyResponse.Draw.class),
                @DiscriminatorMapping(value = "MESSAGE", schema = InvitationVerifyResponse.Message.class)
        })
public sealed interface InvitationVerifyResponse {

    @Schema(name = "DrawInvitationVerifyResponse", requiredProperties = {"type", "detail"})
    record Draw(@Schema(allowableValues = "DRAW") ContentType type, CodeVerifyResponse detail)
            implements InvitationVerifyResponse {
        public Draw(CodeVerifyResponse detail) {
            this(ContentType.DRAW, detail);
        }
    }

    @Schema(name = "MessageInvitationVerifyResponse", requiredProperties = {"type", "detail"})
    record Message(@Schema(allowableValues = "MESSAGE") ContentType type, MessageSubmissionResponse detail)
            implements InvitationVerifyResponse {
        public Message(MessageSubmissionResponse detail) {
            this(ContentType.MESSAGE, detail);
        }
    }
}
