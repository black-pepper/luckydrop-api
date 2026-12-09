package com.luckydrop.api.service;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.domain.invitationcode.dto.CodeVerifyResponse;
import com.luckydrop.api.domain.invitationcode.dto.DrawStatus;
import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CodeService {

    private final ParticipantInvitationService participantInvitationService;
    private final DrawAvailabilityService drawAvailabilityService;

    @Transactional(readOnly = true)
    public CodeVerifyResponse verifyCode(String contentCode, String invitationCode) {
        InvitationCode code = participantInvitationService.getDrawInvitation(contentCode, invitationCode);

        if (!code.isActive()) {
            throw new DrawEventException(ErrorCode.CODE_INACTIVE);
        }
        if (code.isExpired()) {
            throw new DrawEventException(ErrorCode.CODE_EXPIRED);
        }

        DrawStatus drawStatus = drawAvailabilityService.getDrawStatus(code);
        CodeVerifyResponse response = new CodeVerifyResponse(code, drawStatus);
        participantInvitationService.recordDrawAccess(code);
        return response;
    }

}
