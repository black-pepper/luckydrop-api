package com.luckydrop.api.service;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.domain.content.dto.ParticipantContentDetailResponse;
import com.luckydrop.api.domain.content.entity.Content;
import com.luckydrop.api.domain.content.entity.ContentType;
import com.luckydrop.api.domain.content.repository.ContentRepository;
import com.luckydrop.api.domain.invitationcode.dto.InvitationVerifyResponse;
import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import com.luckydrop.api.domain.message.entity.SubmissionStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.function.Consumer;

@Service
@RequiredArgsConstructor
public class ContentService {

    private final ContentRepository contentRepository;
    private final Clock clock;
    private final CodeService codeService;
    private final ParticipantMessageService participantMessageService;

    public InvitationVerifyResponse verifyInvitation(
            String contentCode, String invitationCode, Consumer<String> checkInvitationBudget) {
        var type = contentRepository.findActiveTypeByCode(contentCode);
        boolean message = type.orElse(null) == ContentType.MESSAGE;
        String lookupCode = message ? InvitationCode.normalizeMessageCode(invitationCode) : invitationCode;
        checkInvitationBudget.accept(lookupCode);
        if (type.isEmpty()) {
            throw new DrawEventException(ErrorCode.CONTENT_NOT_FOUND);
        }
        return message
                ? new InvitationVerifyResponse.Message(participantMessageService.getAccess(contentCode, lookupCode))
                : new InvitationVerifyResponse.Draw(codeService.verifyCode(contentCode, lookupCode));
    }

    @Transactional(readOnly = true)
    public ParticipantContentDetailResponse getDetail(String contentCode) {
        Content content = contentRepository.findByCodeWithUser(contentCode)
                .orElseThrow(() -> new DrawEventException(ErrorCode.CONTENT_NOT_FOUND));

        if (content.isDeleted()) {
            throw new DrawEventException(ErrorCode.CONTENT_NOT_FOUND);
        }

        return new ParticipantContentDetailResponse(content, content.isMessage()
                ? SubmissionStatus.at(content, OffsetDateTime.now(clock)) : null);
    }
}
