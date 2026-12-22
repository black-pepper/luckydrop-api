package com.luckydrop.api.service;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.domain.content.entity.ContentType;
import com.luckydrop.api.domain.content.repository.ContentRepository;
import com.luckydrop.api.domain.content.entity.Content;
import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import com.luckydrop.api.domain.invitationcode.repository.InvitationCodeRepository;
import com.luckydrop.api.domain.drawresult.dto.DrawResponse;
import com.luckydrop.api.domain.drawresult.entity.DrawResult;
import com.luckydrop.api.domain.drawresult.repository.DrawResultRepository;
import com.luckydrop.api.domain.reward.entity.Reward;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Random;

@Slf4j
@Service
@RequiredArgsConstructor
public class DrawService {

    private final InvitationCodeRepository invitationCodeRepository;
    private final ContentRepository contentRepository;
    private final DrawResultRepository drawResultRepository;
    private final DrawAvailabilityService drawAvailabilityService;
    private final ParticipantInvitationService participantInvitationService;
    private final Random random = new Random();

    private final Clock clock;

    @Transactional
    public DrawResponse draw(String contentCode, String invitationCodeValue) {
        if (contentRepository.existsByCodeAndType(contentCode, ContentType.MESSAGE)) {
            throw new DrawEventException(ErrorCode.CONTENT_TYPE_INVALID);
        }

        InvitationCode invitationCode = invitationCodeRepository.findByContentCodeAndCodeWithLock(
                        contentCode,
                        invitationCodeValue
                )
                .orElseThrow(() -> new DrawEventException(ErrorCode.CODE_NOT_FOUND));

        invitationCode.getContent().requireRewardType();
        validateInvitationCode(invitationCode);

        List<Reward> availableRewards = drawAvailabilityService.findAvailableRewards(invitationCode, true);

        if (availableRewards.isEmpty()) {
            throw new DrawEventException(ErrorCode.NO_AVAILABLE_REWARD);
        }

        Reward selectedReward = selectReward(availableRewards);
        if (selectedReward.isLotteryMode()) {
            selectedReward.decreasePoolCount();
        } else {
            selectedReward.decreaseStock();
        }

        int drawNo = drawResultRepository.findNextDrawNo(invitationCode.getId());

        DrawResult result = DrawResult.builder()
                .invitationCode(invitationCode)
                .content(invitationCode.getContent())
                .reward(selectedReward)
                .drawNo(drawNo)
                .build();
        drawResultRepository.save(result);

        invitationCode.use();
        participantInvitationService.recordDrawAccess(invitationCode);

        log.info("Draw completed: resultId={}", result.getId());

        return new DrawResponse(result, invitationCode.getRemainingCount());
    }

    private Reward selectReward(List<Reward> rewards) {
        int totalWeight = rewards.stream().mapToInt(Reward::getEffectiveWeight).sum();
        int pick = random.nextInt(totalWeight);
        int cumulative = 0;
        for (Reward reward : rewards) {
            cumulative += reward.getEffectiveWeight();
            if (pick < cumulative) {
                return reward;
            }
        }
        return rewards.get(rewards.size() - 1);
    }

    private void validateInvitationCode(InvitationCode invitationCode) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        invitationCode.requireUsableAt(now);
        if (invitationCode.getContent().isDeleted()) {
            throw new DrawEventException(ErrorCode.CODE_INACTIVE);
        }
        if (invitationCode.hasNoRemaining()) {
            throw new DrawEventException(ErrorCode.CODE_NO_REMAINING);
        }
        validateContentPeriod(invitationCode.getContent(), now);
    }

    private void validateContentPeriod(Content content, OffsetDateTime now) {
        if (content.isNotStartedAt(now)) {
            throw new DrawEventException(ErrorCode.CONTENT_NOT_STARTED);
        }
        if (content.hasEndedAt(now)) {
            throw new DrawEventException(ErrorCode.CONTENT_EXPIRED);
        }
    }
}
