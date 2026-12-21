package com.luckydrop.api.service;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.common.exception.FieldValidationException;
import com.luckydrop.api.domain.content.entity.Content;
import com.luckydrop.api.domain.content.entity.ContentType;
import com.luckydrop.api.domain.content.repository.ContentRepository;
import com.luckydrop.api.domain.invitationcode.dto.InvitationCodeBatchCreateRequest;
import com.luckydrop.api.domain.invitationcode.dto.InvitationCodeCreateRequest;
import com.luckydrop.api.domain.invitationcode.dto.InvitationCodeResponse;
import com.luckydrop.api.domain.invitationcode.dto.InvitationCodeUpdateRequest;
import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import com.luckydrop.api.domain.invitationcode.repository.InvitationCodeRepository;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class ManagerInvitationCodeService {

    private final InvitationCodeRepository invitationCodeRepository;
    private final ContentRepository contentRepository;
    private final CurrentUserService currentUserService;
    private final Clock clock;
    private final VersusCommandService versusCommands;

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
        Content content = getOwnedContentForMutation(contentCode);
        String code = InvitationCode.normalizeCode(request.getCode(), "code");
        InvitationCode invitation = buildInvitationCode(content, code, request.getName(),
                request.getAllowedDrawCount(), request.getExpiresAt(), OffsetDateTime.now(clock));
        insertInvitations(List.of(invitation));
        return new InvitationCodeResponse(invitation);
    }

    @Transactional
    public List<InvitationCodeResponse> createInvitationCodes(String contentCode, InvitationCodeBatchCreateRequest request) {
        Content content = getOwnedContentForMutation(contentCode);
        OffsetDateTime now = OffsetDateTime.now(clock);
        Set<String> batchCodes = new HashSet<>();
        List<InvitationCode> invitations = new ArrayList<>();
        var items = request.getInvitationCodes();
        for (int i = 0; i < items.size(); i++) {
            var item = items.get(i);
            String code = InvitationCode.normalizeCode(item.getCode(), "invitationCodes[" + i + "].code");
            InvitationCode invitation = buildInvitationCode(content, code, item.getName(),
                    item.getAllowedDrawCount(), item.getExpiresAt(), now);
            if (!batchCodes.add(code)) {
                throw new DrawEventException(ErrorCode.DRAW_CODE_DUPLICATE);
            }
            invitations.add(invitation);
        }

        // Acquire unique-index entries in the same order across batches, preserving response order.
        List<InvitationCode> insertOrder = invitations.stream()
                .sorted(Comparator.comparing(InvitationCode::getCode))
                .toList();
        insertInvitations(insertOrder);
        return invitations.stream().map(InvitationCodeResponse::new).toList();
    }

    private void insertInvitations(List<InvitationCode> invitations) {
        try {
            invitationCodeRepository.saveAllAndFlush(invitations);
        } catch (DataIntegrityViolationException e) {
            for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                if (cause instanceof ConstraintViolationException violation
                        && "23505".equals(violation.getSQLState())
                        && "invitation_codes_content_id_code_key".equals(violation.getConstraintName())) {
                    throw new DrawEventException(ErrorCode.DRAW_CODE_DUPLICATE);
                }
            }
            throw e;
        }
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
        String name = invitationName(invitation.getContent(), request.getName());
        if (invitation.getContent().isVersus()) {
            versusCommands.contentAccessChanged(invitation.getContent());
        }
        invitation.update(name, count, request.getExpiresAt(), request.getActive());
        return new InvitationCodeResponse(invitation);
    }

    @Transactional
    public void deleteInvitationCode(String contentCode, Long invitationCodeId) {
        var invitation = getOwnedInvitationForUpdate(contentCode, invitationCodeId);
        if (invitation.getContent().isVersus()) {
            versusCommands.contentAccessChanged(invitation.getContent());
        }
        invitation.delete();
    }

    private int allowedCount(Content content, Integer count, boolean creating) {
        if (content.isMessage()) {
            return 1;
        }
        if (content.isVersus()) {
            return 0;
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

    private InvitationCode buildInvitationCode(Content content, String code, String name, Integer count,
                                               OffsetDateTime expiresAt, OffsetDateTime now) {
        int allowedCount = allowedCount(content, count, true);
        validateExpiration(expiresAt, null, now);
        return new InvitationCode(code, invitationName(content, name), content, allowedCount, expiresAt);
    }

    private String invitationName(Content content, String name) {
        if (!content.isVersus()) {
            return name;
        }
        if (name == null || name.isBlank() || name.indexOf(0) != -1) {
            throw new FieldValidationException("name", "공개 닉네임을 입력해 주세요.");
        }
        return name.strip();
    }

    private Content getOwnedContentForMutation(String contentCode) {
        if (contentRepository.findActiveTypeByCode(contentCode).orElse(null) == ContentType.VERSUS) {
            return validateOwner(contentRepository.findByCodeForUpdate(contentCode)
                    .orElseThrow(() -> new DrawEventException(ErrorCode.CONTENT_NOT_FOUND)));
        }
        return getOwnedContent(contentCode);
    }

    private Content getOwnedContent(String contentCode) {
        return validateOwner(contentRepository.findByCodeWithUser(contentCode)
                .orElseThrow(() -> new DrawEventException(ErrorCode.CONTENT_NOT_FOUND)));
    }

    private InvitationCode getOwnedInvitationForUpdate(String contentCode, Long invitationCodeId) {
        Content content = getOwnedContentForMutation(contentCode);
        if (content.isVersus()) {
            return getScopedInvitation(content, invitationCodeId);
        }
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
