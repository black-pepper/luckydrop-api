package com.luckydrop.api.service;

import com.luckydrop.api.domain.invitationcode.dto.CodeVerifyResponse;
import com.luckydrop.api.domain.invitationcode.dto.DrawStatus;
import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;

@Service
@RequiredArgsConstructor
public class CodeService {

    private final ParticipantInvitationService participantInvitationService;
    private final DrawAvailabilityService drawAvailabilityService;

    private final Clock clock;

    @Transactional(readOnly = true)
    public CodeVerifyResponse verifyCode(String contentCode, String invitationCode) {
        InvitationCode code = participantInvitationService.getDrawInvitation(contentCode, invitationCode);

        code.requireUsableAt(OffsetDateTime.now(clock));

        DrawStatus drawStatus = drawAvailabilityService.getDrawStatus(code);
        CodeVerifyResponse response = new CodeVerifyResponse(code, drawStatus);
        participantInvitationService.recordDrawAccess(code);
        return response;
    }

}
