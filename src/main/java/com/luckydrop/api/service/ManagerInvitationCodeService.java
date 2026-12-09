package com.luckydrop.api.service;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.common.exception.FieldValidationException;
import com.luckydrop.api.domain.content.entity.Content;
import com.luckydrop.api.domain.content.repository.ContentRepository;
import com.luckydrop.api.domain.invitationcode.dto.InvitationCodeBatchCreateRequest;
import com.luckydrop.api.domain.invitationcode.dto.InvitationCodeCreateRequest;
import com.luckydrop.api.domain.invitationcode.dto.InvitationCodeResponse;
import com.luckydrop.api.domain.invitationcode.dto.InvitationCodeUpdateRequest;
import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import com.luckydrop.api.domain.invitationcode.repository.InvitationCodeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.HashSet;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class ManagerInvitationCodeService {

    private final InvitationCodeRepository invitationCodeRepository;
    private final ContentRepository contentRepository;
    private final CurrentUserService currentUserService;
    private final Clock clock;

    @Transactional(readOnly = true)
    public List<InvitationCodeResponse> getInvitationCodesByContent(String contentCode) {
        Content content = getOwnedContent(contentCode);
        return invitationCodeRepository.findAllByContentId(content.getId())
                .stream()
                .map(InvitationCodeResponse::new)
                .toList();
    }

    @Transactional(readOnly = true)
    public InvitationCodeResponse getInvitationCode(String contentCode, Long invitationCodeId) {
        return new InvitationCodeResponse(getScopedInvitation(getOwnedContent(contentCode), invitationCodeId));
    }

    @Transactional
    public InvitationCodeResponse createInvitationCode(String contentCode, InvitationCodeCreateRequest request) {
        Content content = getOwnedContentForCreation(contentCode);
        InvitationCode invitation = buildInvitationCode(content, request.getCode(), request.getName(),
                request.getAllowedDrawCount(), request.getExpiresAt(), OffsetDateTime.now(clock));
        return new InvitationCodeResponse(invitationCodeRepository.save(invitation));
    }

    @Transactional
    public List<InvitationCodeResponse> createInvitationCodes(String contentCode, InvitationCodeBatchCreateRequest request) {
        Content content = getOwnedContentForCreation(contentCode);
        OffsetDateTime now = OffsetDateTime.now(clock);
        Set<String> batchCodes = new HashSet<>();
        List<InvitationCode> invitationCodes = request.getInvitationCodes().stream()
                .map(item -> {
                    InvitationCode invitation = buildInvitationCode(content, item.getCode(), item.getName(),
                            item.getAllowedDrawCount(), item.getExpiresAt(), now);
                    if (!batchCodes.add(invitation.getCode())) {
                        throw new DrawEventException(ErrorCode.DRAW_CODE_DUPLICATE);
                    }
                    return invitation;
                })
                .toList();
        return invitationCodeRepository.saveAll(invitationCodes).stream()
                .map(InvitationCodeResponse::new)
                .toList();
    }

    @Transactional
    public InvitationCodeResponse updateInvitationCode(
            String contentCode, Long invitationCodeId, InvitationCodeUpdateRequest request) {
        InvitationCode invitation = getOwnedInvitationForUpdate(contentCode, invitationCodeId);
        int count = allowedCount(invitation.getContent(), request.getAllowedDrawCount(), false);
        if (count < invitation.getUsedDrawCount()) {
            throw new FieldValidationException("allowedDrawCount", "허용 추첨 횟수는 이미 사용한 횟수 이상이어야 합니다.");
        }
        validateExpiration(request.getExpiresAt(), invitation.getExpiresAt(), OffsetDateTime.now(clock));
        invitation.update(request.getName(), count, request.getExpiresAt(), request.getActive());
        return new InvitationCodeResponse(invitation);
    }

    @Transactional
    public void deleteInvitationCode(String contentCode, Long invitationCodeId) {
        getOwnedInvitationForUpdate(contentCode, invitationCodeId).delete();
    }

    private int allowedCount(Content content, Integer count, boolean creating) {
        if (content.isMessage()) {
            return 1;
        }
        content.requireRewardType();
        if (count == null) {
            if (!creating) {
                throw new DrawEventException(ErrorCode.INVITATION_CODE_ALLOWED_COUNT_REQUIRED,
                        "allowedDrawCount", ErrorCode.INVITATION_CODE_ALLOWED_COUNT_REQUIRED.getMessage());
            }
            throw new FieldValidationException("allowedDrawCount", "허용 추첨 횟수를 입력해 주세요.");
        }
        if (count < 0) {
            throw new FieldValidationException("allowedDrawCount", "허용 추첨 횟수는 0 이상이어야 합니다.");
        }
        return count;
    }

    private void validateExpiration(OffsetDateTime expiresAt, OffsetDateTime previous, OffsetDateTime now) {
        if (expiresAt != null && (previous == null || !expiresAt.isEqual(previous)) && !expiresAt.isAfter(now)) {
            throw new FieldValidationException("expiresAt", "만료 시각은 현재 시각보다 늦어야 합니다.");
        }
    }

    private InvitationCode buildInvitationCode(Content content, String rawCode, String name, Integer count,
                                               OffsetDateTime expiresAt, OffsetDateTime now) {
        int allowedCount = allowedCount(content, count, true);
        validateExpiration(expiresAt, null, now);
        String code = content.isMessage() ? InvitationCode.normalizeMessageCode(rawCode) : rawCode;
        if (invitationCodeRepository.existsIncludingDeleted(content.getId(), code)) {
            throw new DrawEventException(ErrorCode.DRAW_CODE_DUPLICATE);
        }
        return new InvitationCode(code, name, content, allowedCount, expiresAt);
    }

    private Content getOwnedContent(String contentCode) {
        return validateOwner(contentRepository.findByCodeWithUser(contentCode)
                .orElseThrow(() -> new DrawEventException(ErrorCode.CONTENT_NOT_FOUND)));
    }

    private Content getOwnedContentForCreation(String contentCode) {
        // Serialize duplicate detection and insertion for the same content, including DRAW batches.
        return validateOwner(contentRepository.findByCodeForUpdate(contentCode)
                .orElseThrow(() -> new DrawEventException(ErrorCode.CONTENT_NOT_FOUND)));
    }

    private InvitationCode getOwnedInvitationForUpdate(String contentCode, Long invitationCodeId) {
        Content content = getOwnedContent(contentCode);
        if (content.isMessage()) {
            // Message writes share the content lock and load the invitation after acquiring it.
            Content lockedContent = contentRepository.findByCodeForUpdate(contentCode)
                    .orElseThrow(() -> new DrawEventException(ErrorCode.CONTENT_NOT_FOUND));
            return getScopedInvitation(lockedContent, invitationCodeId);
        }
        return invitationCodeRepository.findByContentIdAndIdForUpdate(content.getId(), invitationCodeId)
                .orElseThrow(() -> new DrawEventException(ErrorCode.DRAW_CODE_NOT_FOUND));
    }

    private Content validateOwner(Content content) {
        if (content.isDeleted()) {
            throw new DrawEventException(ErrorCode.CONTENT_NOT_FOUND);
        }
        if (!currentUserService.isContentOwner(content)) {
            throw new DrawEventException(ErrorCode.FORBIDDEN_CONTENT_ACCESS);
        }
        return content;
    }

    private InvitationCode getScopedInvitation(Content content, Long invitationCodeId) {
        return invitationCodeRepository.findByContentIdAndId(content.getId(), invitationCodeId)
                .orElseThrow(() -> new DrawEventException(ErrorCode.DRAW_CODE_NOT_FOUND));
    }
}
