package com.luckydrop.api.service;

import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import com.luckydrop.api.domain.drawresult.dto.DrawResultResponse;
import com.luckydrop.api.domain.drawresult.repository.DrawResultRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class ResultService {

    private final DrawResultRepository drawResultRepository;
    private final ParticipantInvitationService participantInvitationService;

    @Transactional(readOnly = true)
    public List<DrawResultResponse> getResultsByCode(String contentCode, String invitationCode) {
        InvitationCode code = participantInvitationService.getDrawInvitation(contentCode, invitationCode);

        return drawResultRepository.findByDrawCodeIdOrderByDrawnAtDesc(code.getId())
                .stream()
                .map(DrawResultResponse::new)
                .toList();
    }
}
