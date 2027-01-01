package com.luckydrop.api.service;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.domain.content.entity.Content;
import com.luckydrop.api.domain.content.entity.ContentType;
import com.luckydrop.api.domain.content.repository.ContentRepository;
import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import com.luckydrop.api.domain.invitationcode.repository.InvitationCodeRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class ParticipantInvitationService {

    private final InvitationCodeRepository invitationCodeRepository;
    private final ContentRepository contentRepository;
    private final ParticipationHistoryService participationHistoryService;

    public InvitationCode getDrawInvitation(String contentCode, String invitationCode) {
        InvitationCode code = invitationCodeRepository.findByContentCodeAndCodeWithContent(contentCode, invitationCode)
                .orElseThrow(() -> new DrawEventException(
                        contentRepository.existsByCodeAndType(contentCode, ContentType.MESSAGE)
                                ? ErrorCode.CONTENT_TYPE_INVALID : ErrorCode.CODE_NOT_FOUND));
        code.getContent().requireRewardType();
        return code;
    }

    public InvitationCode getMessageInvitation(Content content, String invitationCode) {
        return getInvitation(content, invitationCode);
    }

    private InvitationCode getInvitation(Content content, String invitationCode) {
        return invitationCodeRepository.findByContentIdAndCode(content.getId(), invitationCode)
                .orElseThrow(() -> new DrawEventException(ErrorCode.CODE_NOT_FOUND));
    }

    public InvitationCode getVersusInvitation(Content content, String invitationCode, OffsetDateTime now) {
        content.requireType(ContentType.VERSUS);
        InvitationCode code = getInvitation(content, invitationCode);
        code.requireUsableAt(now);
        return code;
    }

    public void recordDrawAccess(InvitationCode code) {
        try {
            participationHistoryService.recordCurrentUserAccessIfAuthenticated(code.getContent(), code.getCode());
        } catch (Exception e) {
            log.warn("Failed to record participation history: contentId={}, exceptionType={}",
                    code.getContent().getId(), e.getClass().getSimpleName());
        }
    }
}
