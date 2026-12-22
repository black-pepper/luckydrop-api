package com.luckydrop.api.service;

import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import com.luckydrop.api.domain.reward.dto.RewardResponse;
import com.luckydrop.api.domain.reward.entity.Reward;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class RewardService {

    private final ParticipantInvitationService participantInvitationService;
    private final DrawAvailabilityService drawAvailabilityService;

    @Transactional(readOnly = true)
    public List<RewardResponse> getAvailableRewards(String contentCode, String invitationCode) {
        InvitationCode code = participantInvitationService.getDrawInvitation(contentCode, invitationCode);

        List<Reward> rewards = drawAvailabilityService.findAvailableRewards(code, false);

        return RewardResponse.of(rewards);
    }
}
