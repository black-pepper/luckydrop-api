package com.luckydrop.api.service;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.domain.content.dto.ManagerContentCreateRequest;
import com.luckydrop.api.domain.content.dto.ManagerContentDeleteResponse;
import com.luckydrop.api.domain.content.dto.ManagerContentDetailResponse;
import com.luckydrop.api.domain.content.dto.ManagerContentResponse;
import com.luckydrop.api.domain.content.dto.ManagerContentUpdateRequest;
import com.luckydrop.api.domain.content.entity.Content;
import com.luckydrop.api.domain.content.entity.ContentType;
import com.luckydrop.api.domain.content.repository.ContentRepository;
import com.luckydrop.api.domain.user.entity.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ManagerContentService {

    private final ContentRepository contentRepository;
    private final CurrentUserService currentUserService;
    private final VersusCommandService versusCommands;

    @Transactional
    public ManagerContentResponse create(ManagerContentCreateRequest request) {
        ContentType type = request.getType();
        User user = currentUserService.getCurrentUserEntity();
        if (type != ContentType.DRAW && type != ContentType.MESSAGE && type != ContentType.VERSUS) {
            throw new DrawEventException(ErrorCode.CONTENT_TYPE_INVALID);
        }
        validatePeriod(request.getStartAt(), request.getEndAt());

        Content content = new Content(
                generateUniqueCode(),
                type,
                user,
                type == ContentType.VERSUS ? VersusCommandService.title(request.getTitle()) : request.getTitle(),
                request.getDescription(),
                request.getStartAt(),
                request.getEndAt()
        );

        contentRepository.save(content);
        if (content.isVersus()) {
            versusCommands.createConfiguration(content, request.getDetail());
        }
        return new ManagerContentResponse(content);
    }

    @Transactional(readOnly = true)
    public ManagerContentDetailResponse getDetail(String contentCode) {
        return new ManagerContentDetailResponse(getOwnedActiveContent(contentCode));
    }

    @Transactional(readOnly = true)
    public List<ManagerContentResponse> getContents() {
        return currentUserService.findCurrentUserEntity()
                .map(user -> contentRepository.findAllActiveByUserIdWithUser(user.getId())
                        .stream()
                        .map(ManagerContentResponse::new)
                        .toList())
                .orElseGet(List::of);
    }

    @Transactional(noRollbackFor = VersusDeadlineException.class)
    public ManagerContentResponse update(String contentCode, ManagerContentUpdateRequest request) {
        Content content = getOwnedUpdatableContent(contentCode);
        validatePeriod(request.getStartAt(), request.getEndAt());
        String title = content.isVersus() ? VersusCommandService.title(request.getTitle()) : request.getTitle();
        if (content.isVersus()) {
            versusCommands.requireEditableContent(content);
        }
        content.update(title, request.getDescription(), request.getStartAt(), request.getEndAt());

        return new ManagerContentResponse(content);
    }

    @Transactional
    public ManagerContentDeleteResponse delete(String contentCode) {
        Content content = getOwnedUpdatableContent(contentCode);
        if (content.isVersus()) {
            versusCommands.contentDeleted(content);
        }
        content.delete();
        return new ManagerContentDeleteResponse(content.getCode());
    }

    private Content getOwnedActiveContent(String contentCode) {
        Content content = contentRepository.findByCodeWithUser(contentCode)
                .orElseThrow(() -> new DrawEventException(ErrorCode.CONTENT_NOT_FOUND));

        if (content.isDeleted() || !currentUserService.isContentOwner(content)) {
            throw new DrawEventException(ErrorCode.CONTENT_NOT_FOUND);
        }
        return content;
    }

    private Content getOwnedUpdatableContent(String contentCode) {
        Content content = contentRepository.findByCodeForUpdate(contentCode)
                .orElseThrow(() -> new DrawEventException(ErrorCode.CONTENT_NOT_FOUND));

        if (!currentUserService.isContentOwner(content)) {
            throw new DrawEventException(ErrorCode.CONTENT_NOT_FOUND);
        }
        if (content.isDeleted()) {
            throw new DrawEventException(ErrorCode.CONTENT_ALREADY_DELETED);
        }
        return content;
    }

    private void validatePeriod(OffsetDateTime startAt, OffsetDateTime endAt) {
        if (startAt != null && endAt != null && !startAt.isBefore(endAt)) {
            throw new DrawEventException(ErrorCode.CONTENT_PERIOD_INVALID,
                    "endAt", ErrorCode.CONTENT_PERIOD_INVALID.getMessage());
        }
    }

    private String generateUniqueCode() {
        String code;
        do {
            code = UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT);
        } while (contentRepository.existsByCode(code));
        return code;
    }
}
