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

@Service
@RequiredArgsConstructor
public class ContentService {

    private final ContentRepository contentRepository;
    private final Clock clock;
    private final CodeService codeService;
    private final ParticipantMessageService participantMessageService;
    private final VersusQueryService versusQueries;
    private final VersusLifecycleService versusLifecycle;

    public ContentType findActiveType(String contentCode) {
        return contentRepository.findActiveTypeByCode(contentCode).orElse(null);
    }

    public InvitationVerifyResponse verifyInvitation(String contentCode, String invitationCode, ContentType type) {
        if (type == null) {
            throw new DrawEventException(ErrorCode.CONTENT_NOT_FOUND);
        }
        return switch (type) {
            case MESSAGE -> new InvitationVerifyResponse.Message(participantMessageService.getAccess(contentCode, invitationCode));
            case DRAW, QUIZ -> verifyDrawInvitation(contentCode, invitationCode);
            case VERSUS -> verifyVersusInvitation(contentCode, invitationCode);
        };
    }

    private InvitationVerifyResponse.Draw verifyDrawInvitation(String contentCode, String invitationCode) {
        try {
            return new InvitationVerifyResponse.Draw(codeService.verifyCode(contentCode, invitationCode));
        } catch (DrawEventException failure) {
            // A cached DRAW type can outlive a soft delete. Keep the public 404 contract.
            if (failure.getErrorCode() == ErrorCode.CODE_NOT_FOUND && !contentRepository.existsByCode(contentCode)) {
                throw new DrawEventException(ErrorCode.CONTENT_NOT_FOUND);
            }
            throw failure;
        }
    }

    public InvitationVerifyResponse.Versus verifyVersusInvitation(String contentCode, String invitationCode) {
        versusLifecycle.reconcile(contentCode);
        return new InvitationVerifyResponse.Versus(versusQueries.verify(contentCode, invitationCode));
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
