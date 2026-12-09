package com.luckydrop.api.service;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.common.exception.FieldValidationException;
import com.luckydrop.api.domain.content.entity.Content;
import com.luckydrop.api.domain.content.entity.ContentType;
import com.luckydrop.api.domain.content.repository.ContentRepository;
import com.luckydrop.api.domain.invitationcode.dto.InvitationCodeBatchCreateItem;
import com.luckydrop.api.domain.invitationcode.dto.InvitationCodeBatchCreateRequest;
import com.luckydrop.api.domain.invitationcode.dto.InvitationCodeCreateRequest;
import com.luckydrop.api.domain.invitationcode.dto.InvitationCodeResponse;
import com.luckydrop.api.domain.invitationcode.dto.InvitationCodeUpdateRequest;
import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import com.luckydrop.api.domain.invitationcode.repository.InvitationCodeRepository;
import com.luckydrop.api.domain.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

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
    public InvitationCodeResponse getInvitationCode(Long invitationCodeId) {
        return new InvitationCodeResponse(getOwnedInvitationCode(invitationCodeId));
    }

    @Transactional
    public InvitationCodeResponse createInvitationCode(InvitationCodeCreateRequest request) {
        Content content = getOwnedContentForUpdate(request.getContentCode());
        String code = request.getCode();
        if (content.isMessageBox()) {
            if (request.getExpiresAt() != null && !request.getExpiresAt().isAfter(OffsetDateTime.now(clock))) {
                throw new DrawEventException(ErrorCode.VALIDATION_FAILED,
                        "expiresAt", "만료 시각은 현재 시각보다 늦어야 합니다.");
            }
            code = InvitationCode.normalizeMessageCode(code);
            if (invitationCodeRepository.existsIncludingDeleted(content.getId(), code)) {
                throw new DrawEventException(ErrorCode.DRAW_CODE_DUPLICATE);
            }
        } else {
            validateCount(request.getAllowedDrawCount(), true);
            if (invitationCodeRepository.existsIncludingDeleted(content.getId(), code)) {
                throw new DrawEventException(ErrorCode.DRAW_CODE_DUPLICATE);
            }
        }
        InvitationCode invitationCode = buildInvitationCode(
                code,
                request.getName(),
                content.isMessageBox() ? 1 : request.getAllowedDrawCount(),
                request.getExpiresAt(),
                content
        );
        return new InvitationCodeResponse(invitationCodeRepository.save(invitationCode));
    }

    @Transactional
    public List<InvitationCodeResponse> createInvitationCodes(InvitationCodeBatchCreateRequest request) {
        Content content = getOwnedContentForUpdate(request.getContentCode());
        content.requireRewardType();
        validateDuplicateCodes(request.getInvitationCodes(), content.getId());

        List<InvitationCode> invitationCodes = request.getInvitationCodes().stream()
                .map(item -> buildInvitationCode(
                        item.getCode(),
                        item.getName(),
                        item.getAllowedDrawCount(),
                        item.getExpiresAt(),
                        content
                ))
                .toList();

        return invitationCodeRepository.saveAll(invitationCodes).stream()
                .map(InvitationCodeResponse::new)
                .toList();
    }

    @Transactional
    public InvitationCodeResponse updateInvitationCode(Long invitationCodeId, InvitationCodeUpdateRequest request) {
        InvitationCode invitationCode = getOwnedInvitationCodeForUpdate(invitationCodeId);
        if (invitationCode.getContent().isMessageBox()) {
            invitationCode.updateMessageInvitation(request.getName(), request.getActive());
        } else {
            validateCount(request.getAllowedDrawCount(), false);
            if (request.getAllowedDrawCount() < invitationCode.getUsedDrawCount()) {
                throw new FieldValidationException("allowedDrawCount", "허용 추첨 횟수는 이미 사용한 횟수 이상이어야 합니다.");
            }
            invitationCode.update(
                    request.getName(),
                    request.getAllowedDrawCount(),
                    request.getExpiresAt(),
                    request.getActive()
            );
        }
        return new InvitationCodeResponse(invitationCode);
    }

    @Transactional
    public void deleteInvitationCode(Long invitationCodeId) {
        InvitationCode invitationCode = getOwnedInvitationCodeForUpdate(invitationCodeId);
        invitationCode.delete();
    }

    private void validateCount(Integer count, boolean creating) {
        if (count == null) {
            if (!creating) throw new DrawEventException(ErrorCode.INVITATION_CODE_ALLOWED_COUNT_REQUIRED);
            throw new FieldValidationException("allowedDrawCount", "허용 추첨 횟수를 입력해 주세요.");
        }
        if (count < 0) {
            throw new FieldValidationException("allowedDrawCount", "허용 추첨 횟수는 0 이상이어야 합니다.");
        }
    }

    private void validateDuplicateCodes(List<InvitationCodeBatchCreateItem> items, Long contentId) {
        Set<String> codes = items.stream()
                .map(InvitationCodeBatchCreateItem::getCode)
                .collect(Collectors.toSet());
        if (codes.size() != items.size()) {
            throw new DrawEventException(ErrorCode.DRAW_CODE_DUPLICATE);
        }

        boolean hasExistingCode = items.stream()
                .map(InvitationCodeBatchCreateItem::getCode)
                .anyMatch(code -> invitationCodeRepository.existsIncludingDeleted(contentId, code));
        if (hasExistingCode) {
            throw new DrawEventException(ErrorCode.DRAW_CODE_DUPLICATE);
        }
    }

    private InvitationCode buildInvitationCode(
            String code,
            String name,
            int allowedDrawCount,
            OffsetDateTime expiresAt,
            Content content
    ) {
        return new InvitationCode(
                code,
                name,
                content,
                allowedDrawCount,
                expiresAt
        );
    }

    private Content getOwnedContent(String contentCode) {
        return validateOwner(contentRepository.findByCodeWithUser(contentCode)
                .orElseThrow(() -> new DrawEventException(ErrorCode.CONTENT_NOT_FOUND)));
    }

    private Content getOwnedContentForUpdate(String contentCode) {
        return contentRepository.findByCodeAndTypeForUpdate(contentCode, ContentType.MESSAGEBOX)
                .map(this::validateOwner)
                .orElseGet(() -> getOwnedContent(contentCode));
    }

    private InvitationCode getOwnedInvitationCodeForUpdate(Long invitationCodeId) {
        // Resolve only the immutable relationship before locking. Load the invitation itself after the lock.
        var messageContentId = invitationCodeRepository.findMessageContentIdByInvitationId(invitationCodeId);
        if (messageContentId.isEmpty()) {
            return getOwnedInvitationCode(invitationCodeId);
        }
        Long contentId = messageContentId.get();
        validateOwner(contentRepository.findByIdForUpdate(contentId)
                .orElseThrow(() -> new DrawEventException(ErrorCode.DRAW_CODE_NOT_FOUND)));
        return invitationCodeRepository.findByContentIdAndId(contentId, invitationCodeId)
                .orElseThrow(() -> new DrawEventException(ErrorCode.DRAW_CODE_NOT_FOUND));
    }

    private Content validateOwner(Content content) {
        Long currentUserId = content.isMessageBox()
                ? currentUserService.findCurrentUserEntity().map(User::getId).orElse(null)
                : currentUserService.getCurrentUserEntity().getId();
        if (content.isDeleted()) {
            throw new DrawEventException(ErrorCode.CONTENT_NOT_FOUND);
        }
        if (content.getUser() == null || !content.getUser().getId().equals(currentUserId)) {
            throw new DrawEventException(ErrorCode.FORBIDDEN_CONTENT_ACCESS);
        }
        return content;
    }

    private InvitationCode getOwnedInvitationCode(Long invitationCodeId) {
        return invitationCodeRepository.findByIdWithContentAndUser(invitationCodeId)
                .map(invitationCode -> {
                    if (invitationCode.isDeleted()) {
                        throw new DrawEventException(ErrorCode.DRAW_CODE_NOT_FOUND);
                    }
                    if (invitationCode.getContent() == null) {
                        throw new DrawEventException(ErrorCode.CONTENT_NOT_FOUND);
                    }
                    validateOwner(invitationCode.getContent());
                    return invitationCode;
                })
                .orElseThrow(() -> new DrawEventException(ErrorCode.DRAW_CODE_NOT_FOUND));
    }
}
