package com.luckydrop.api.service;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.common.exception.MessageEventException;
import com.luckydrop.api.domain.content.entity.ContentType;
import com.luckydrop.api.domain.content.repository.ContentRepository;
import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import com.luckydrop.api.domain.invitationcode.repository.InvitationCodeRepository;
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
    private final InvitationCodeRepository invitationCodeRepository;
    private final ContentRepository contentRepository;

    @Transactional(readOnly = true)
    public List<DrawResultResponse> getResultsByCode(String contentCode, String invitationCode) {
        InvitationCode code = invitationCodeRepository.findByContentCodeAndCodeWithContent(contentCode, invitationCode)
                .orElseThrow(() -> contentRepository.existsByCodeAndType(contentCode, ContentType.MESSAGEBOX)
                        ? new MessageEventException(ErrorCode.CONTENT_TYPE_INVALID)
                        : new DrawEventException(ErrorCode.CODE_NOT_FOUND));

        code.getContent().requireRewardType();

        return drawResultRepository.findByDrawCodeIdOrderByDrawnAtDesc(code.getId())
                .stream()
                .map(DrawResultResponse::new)
                .toList();
    }
}
