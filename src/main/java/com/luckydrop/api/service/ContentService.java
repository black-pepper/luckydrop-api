package com.luckydrop.api.service;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.domain.content.dto.ParticipantContentDetailResponse;
import com.luckydrop.api.domain.content.entity.Content;
import com.luckydrop.api.domain.content.entity.ContentType;
import com.luckydrop.api.domain.content.repository.ContentRepository;
import com.luckydrop.api.domain.invitationcode.dto.InvitationVerifyResponse;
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
    private final VersusQueryService versusQueries;
    private final VersusLifecycleService versusLifecycle;

    public InvitationVerifyResponse verifyInvitation(
            String contentCode, String invitationCode, Consumer<ContentType> onTypeResolved) {
        var type = contentRepository.findActiveTypeByCode(contentCode);
        if (type.isEmpty()) {
            throw new DrawEventException(ErrorCode.CONTENT_NOT_FOUND);
        }
        onTypeResolved.accept(type.get());
        return switch (type.get()) {
            case MESSAGE -> new InvitationVerifyResponse.Message(participantMessageService.getAccess(contentCode, invitationCode));
            case DRAW, QUIZ -> new InvitationVerifyResponse.Draw(codeService.verifyCode(contentCode, invitationCode));
            case VERSUS -> {
                versusLifecycle.reconcile(contentCode);
                yield new InvitationVerifyResponse.Versus(versusQueries.verify(contentCode, invitationCode));
            }
        };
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
