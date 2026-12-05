package com.luckydrop.api.service;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.domain.content.entity.Content;
import com.luckydrop.api.domain.content.repository.ContentRepository;
import com.luckydrop.api.domain.message.dto.ManagerMessageResponse;
import com.luckydrop.api.domain.message.dto.MessageSummaryResponse;
import com.luckydrop.api.domain.message.dto.MessageSummaryResponse.DrawState;
import com.luckydrop.api.domain.message.entity.Message;
import com.luckydrop.api.domain.message.entity.SubmissionStatus;
import com.luckydrop.api.domain.message.repository.MessageRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

@Service
@RequiredArgsConstructor
public class ManagerMessageService {

    private final CurrentUserService currentUserService;
    private final ContentRepository contentRepository;
    private final MessageRepository messageRepository;
    private final Clock clock;

    @Transactional(readOnly = true)
    public MessageSummaryResponse getSummary(String contentCode) {
        Content content = getOwnedMessageContent(contentRepository.findByCodeWithUser(contentCode));
        MessageRepository.Totals totals = messageRepository.countLiveMessages(content.getId());
        SubmissionStatus status = SubmissionStatus.at(content, OffsetDateTime.now(clock));
        long unopened = totals.getReceivedCount() - totals.getDrawnCount();
        return new MessageSummaryResponse(totals.getReceivedCount(), unopened, status, content.getEndAt(),
                getDrawState(status, totals.getReceivedCount(), unopened));
    }

    @Transactional(readOnly = true)
    public List<ManagerMessageResponse> getMessages(String contentCode) {
        Content content = getOwnedMessageContent(contentRepository.findByCodeWithUser(contentCode));
        return messageRepository.findAllByContentIdAndDeletedAtIsNullOrderByCreatedAtDescIdDesc(content.getId())
                .stream()
                .map(ManagerMessageResponse::new)
                .toList();
    }

    @Transactional(readOnly = true)
    public ManagerMessageResponse getMessage(String contentCode, Long messageId) {
        Content content = getOwnedMessageContent(contentRepository.findByCodeWithUser(contentCode));
        return messageRepository.findByContentIdAndIdAndDeletedAtIsNull(content.getId(), messageId)
                .map(ManagerMessageResponse::new)
                .orElseThrow(() -> new DrawEventException(ErrorCode.MESSAGE_NOT_FOUND));
    }

    @Transactional
    public ManagerMessageResponse draw(String contentCode) {
        Content content = getOwnedMessageContent(contentRepository.findByCodeForUpdate(contentCode));
        OffsetDateTime now = OffsetDateTime.now(clock);
        if (SubmissionStatus.at(content, now) == SubmissionStatus.SCHEDULED) {
            throw new DrawEventException(ErrorCode.CONTENT_NOT_STARTED);
        }
        long candidates = messageRepository.countByContentIdAndDeletedAtIsNullAndDrawnAtIsNull(content.getId());
        if (candidates == 0) {
            throw new DrawEventException(ErrorCode.NO_UNDRAWN_MESSAGE);
        }
        Message message = messageRepository.findUndrawnCandidate(content.getId(),
                ThreadLocalRandom.current().nextLong(candidates));
        message.draw(now);
        return new ManagerMessageResponse(message);
    }

    @Transactional
    public void delete(String contentCode, Long messageId) {
        Content content = getOwnedMessageContent(contentRepository.findByCodeForUpdate(contentCode));
        Message message = messageRepository.findByContentIdAndId(content.getId(), messageId)
                .orElseThrow(() -> new DrawEventException(ErrorCode.MESSAGE_NOT_FOUND));
        if (message.getDrawnAt() != null) {
            throw new DrawEventException(ErrorCode.MESSAGE_ALREADY_DRAWN);
        }
        if (message.getDeletedAt() == null) {
            message.delete(OffsetDateTime.now(clock));
        }
    }

    private Content getOwnedMessageContent(Optional<Content> candidate) {
        Long userId = currentUserService.findCurrentUserEntity()
                .orElseThrow(() -> new DrawEventException(ErrorCode.CONTENT_NOT_FOUND))
                .getId();
        Content content = candidate
                .filter(event -> event.getUser() != null && event.getUser().getId().equals(userId))
                .orElseThrow(() -> new DrawEventException(ErrorCode.CONTENT_NOT_FOUND));
        if (!content.isMessageBox()) {
            throw new DrawEventException(ErrorCode.CONTENT_TYPE_INVALID);
        }
        return content;
    }

    private DrawState getDrawState(SubmissionStatus status, long received, long unopened) {
        if (status == SubmissionStatus.SCHEDULED) {
            return DrawState.NOT_STARTED;
        }
        if (received == 0) {
            return DrawState.EMPTY;
        }
        return unopened == 0 ? DrawState.ALL_OPENED : DrawState.AVAILABLE;
    }
}
