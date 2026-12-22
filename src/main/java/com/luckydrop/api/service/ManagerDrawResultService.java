package com.luckydrop.api.service;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.domain.content.entity.Content;
import com.luckydrop.api.domain.content.repository.ContentRepository;
import com.luckydrop.api.domain.drawresult.dto.ManagerDrawResultSearchCondition;
import com.luckydrop.api.domain.drawresult.dto.ManagerDrawResultResponse;
import com.luckydrop.api.domain.drawresult.dto.DrawResultDeliveryUpdateRequest;
import com.luckydrop.api.domain.drawresult.entity.DrawResult;
import com.luckydrop.api.domain.drawresult.repository.DrawResultRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Service
@RequiredArgsConstructor
public class ManagerDrawResultService {

    private final DrawResultRepository drawResultRepository;
    private final ContentRepository contentRepository;
    private final CurrentUserService currentUserService;

    @Transactional(readOnly = true)
    public Page<ManagerDrawResultResponse> getManagerDrawResults(
            String contentCode,
            ManagerDrawResultSearchCondition condition,
            Pageable pageable
    ) {
        requireOwnedActiveContent(contentRepository.findByCodeWithUser(contentCode));

        return drawResultRepository.searchManagerDrawResults(contentCode, condition, pageable)
                .map(ManagerDrawResultResponse::new);
    }

    @Transactional
    public ManagerDrawResultResponse updateDeliveryStatus(String contentCode, Long drawResultId, DrawResultDeliveryUpdateRequest request) {
        Content content = requireOwnedActiveContent(contentRepository.findByCodeForUpdate(contentCode));
        DrawResult drawResult = drawResultRepository.findByContentIdAndId(content.getId(), drawResultId)
                .orElseThrow(() -> new DrawEventException(ErrorCode.DRAW_RESULT_NOT_FOUND));
        drawResult.updateDelivered(request.getDelivered());
        return new ManagerDrawResultResponse(drawResult);
    }

    private Content requireOwnedActiveContent(Optional<Content> candidate) {
        Content content = candidate.orElseThrow(() -> new DrawEventException(ErrorCode.CONTENT_NOT_FOUND));

        if (content.isDeleted() || !currentUserService.isContentOwner(content)) {
            throw new DrawEventException(ErrorCode.CONTENT_NOT_FOUND);
        }
        content.requireRewardType();
        return content;
    }
}
