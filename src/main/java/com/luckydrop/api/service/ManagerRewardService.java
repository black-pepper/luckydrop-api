package com.luckydrop.api.service;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.domain.content.entity.Content;
import com.luckydrop.api.domain.content.repository.ContentRepository;
import com.luckydrop.api.domain.reward.dto.ManagerRewardResponse;
import com.luckydrop.api.domain.reward.dto.RewardBatchCreateRequest;
import com.luckydrop.api.domain.reward.dto.RewardBatchUpdateRequest;
import com.luckydrop.api.domain.reward.dto.RewardUpdateRequest;
import com.luckydrop.api.domain.reward.entity.Reward;
import com.luckydrop.api.domain.reward.repository.RewardRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ManagerRewardService {

    private final RewardRepository rewardRepository;
    private final ContentRepository contentRepository;
    private final CurrentUserService currentUserService;

    @Transactional(readOnly = true)
    public List<ManagerRewardResponse> getRewardsByContent(String contentCode) {
        Content content = getOwnedContent(contentCode);
        return rewardRepository.findAllByContentId(content.getId())
                .stream()
                .map(ManagerRewardResponse::new)
                .toList();
    }

    @Transactional(readOnly = true)
    public ManagerRewardResponse getReward(String contentCode, Long rewardId) {
        return new ManagerRewardResponse(getScopedReward(getOwnedContent(contentCode), rewardId));
    }

    @Transactional
    public ManagerRewardResponse createReward(String contentCode, RewardUpdateRequest request) {
        Content content = getOwnedContent(contentCode);
        return new ManagerRewardResponse(rewardRepository.save(buildReward(request, content)));
    }

    @Transactional
    public ManagerRewardResponse updateReward(String contentCode, Long rewardId, RewardUpdateRequest request) {
        Reward reward = getScopedReward(getOwnedContent(contentCode), rewardId);
        reward.update(
                request.getName(),
                request.getDescription(),
                request.getWeight(),
                request.getPoolCount(),
                request.getStock(),
                request.getImageUrl(),
                request.getActive(),
                request.getAllowDuplicateReward()
        );
        return new ManagerRewardResponse(reward);
    }

    @Transactional
    public List<ManagerRewardResponse> updateRewards(String contentCode, RewardBatchUpdateRequest request) {
        Content content = getOwnedContent(contentCode);
        return request.getRewards().stream()
                .map(item -> {
                    Reward reward = getScopedReward(content, item.getRewardId());
                    reward.update(
                            item.getName(),
                            item.getDescription(),
                            item.getWeight(),
                            item.getPoolCount(),
                            item.getStock(),
                            item.getImageUrl(),
                            item.getActive(),
                            item.getAllowDuplicateReward()
                    );
                    return new ManagerRewardResponse(reward);
                })
                .toList();
    }

    @Transactional
    public List<ManagerRewardResponse> createRewards(String contentCode, RewardBatchCreateRequest request) {
        Content content = getOwnedContent(contentCode);
        List<Reward> rewards = request.getRewards().stream()
                .map(item -> buildReward(item, content))
                .toList();
        return rewardRepository.saveAll(rewards).stream()
                .map(ManagerRewardResponse::new)
                .toList();
    }

    @Transactional
    public void deleteAllRewardsByContent(String contentCode) {
        Content content = getOwnedContent(contentCode);
        rewardRepository.softDeleteAllByContentId(content.getId(), OffsetDateTime.now());
    }

    @Transactional
    public void deleteReward(String contentCode, Long rewardId) {
        Reward reward = getScopedReward(getOwnedContent(contentCode), rewardId);
        reward.delete();
    }

    private Reward buildReward(RewardUpdateRequest item, Content content) {
        return new Reward(
                item.getName(),
                item.getDescription(),
                item.getWeight(),
                item.getPoolCount(),
                item.getStock(),
                item.getImageUrl(),
                item.getActive(),
                item.getAllowDuplicateReward(),
                content
        );
    }

    private Content getOwnedContent(String contentCode) {
        return contentRepository.findByCodeWithUser(contentCode)
                .map(content -> {
                    if (content.isDeleted()) {
                        throw new DrawEventException(ErrorCode.CONTENT_NOT_FOUND);
                    }
                    if (!currentUserService.isContentOwner(content)) {
                        throw new DrawEventException(ErrorCode.FORBIDDEN_CONTENT_ACCESS);
                    }
                    content.requireRewardType();
                    return content;
                })
                .orElseThrow(() -> new DrawEventException(ErrorCode.CONTENT_NOT_FOUND));
    }

    private Reward getScopedReward(Content content, Long rewardId) {
        return rewardRepository.findByContentIdAndId(content.getId(), rewardId)
                .orElseThrow(() -> new DrawEventException(ErrorCode.REWARD_NOT_FOUND));
    }
}
