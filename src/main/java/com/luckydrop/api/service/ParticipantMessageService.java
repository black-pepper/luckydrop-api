package com.luckydrop.api.service;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.common.exception.MessageEventException;
import com.luckydrop.api.domain.content.entity.Content;
import com.luckydrop.api.domain.content.repository.ContentRepository;
import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import com.luckydrop.api.domain.invitationcode.repository.InvitationCodeRepository;
import com.luckydrop.api.domain.message.dto.MessageSubmissionResponse;
import com.luckydrop.api.domain.message.entity.Message;
import com.luckydrop.api.domain.message.entity.SubmissionStatus;
import com.luckydrop.api.domain.message.repository.MessageRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class ParticipantMessageService {

    private static final int MAX_BODY_LENGTH = 300;
    // ECMAScript trim uses the Unicode space separators plus these line terminators and whitespace.
    private static final String EXTRA_TRIM_WHITESPACE = "\t\n\r\f\u000B\u2028\u2029\uFEFF";

    private final ContentRepository contentRepository;
    private final InvitationCodeRepository invitationCodeRepository;
    private final MessageRepository messageRepository;
    private final Clock clock;

    @Transactional(readOnly = true)
    public MessageSubmissionResponse getAccess(String contentCode, String invitationCode) {
        Content content = getMessageContent(contentRepository.findByCodeWithUser(contentCode));
        InvitationCode invitation = getInvitation(content, invitationCode);
        OffsetDateTime now = OffsetDateTime.now(clock);
        validateInvitation(invitation, now);
        SubmissionStatus status = SubmissionStatus.at(content, now);

        return findMessage(invitation)
                .map(message -> submission(message, status))
                .orElseGet(ParticipantMessageService::notSubmitted);
    }

    @Transactional
    public MessageSubmissionResponse submit(String contentCode, String invitationCode, String body) {
        validateBody(body);
        Content content = getMessageContent(contentRepository.findByCodeForUpdate(contentCode));
        InvitationCode invitation = getInvitation(content, invitationCode);
        OffsetDateTime now = OffsetDateTime.now(clock);
        validateInvitation(invitation, now);
        requireOpen(content, now);
        if (findMessage(invitation).isPresent()) {
            throw new DrawEventException(ErrorCode.MESSAGE_ALREADY_SUBMITTED);
        }

        invitation.use(now);
        Message message = messageRepository.save(new Message(invitation, body, now));
        return submission(message, SubmissionStatus.OPEN);
    }

    @Transactional
    public MessageSubmissionResponse reset(String contentCode, String invitationCode, Long messageId) {
        Content content = getMessageContent(contentRepository.findByCodeForUpdate(contentCode));
        InvitationCode invitation = getInvitation(content, invitationCode);
        OffsetDateTime now = OffsetDateTime.now(clock);
        validateInvitation(invitation, now);
        requireOpen(content, now);
        Message message = findMessage(invitation)
                .filter(existing -> existing.getId().equals(messageId))
                .orElseThrow(() -> new DrawEventException(ErrorCode.MESSAGE_NOT_FOUND));
        if (message.getDrawnAt() != null) {
            throw new DrawEventException(ErrorCode.MESSAGE_ALREADY_DRAWN);
        }

        messageRepository.delete(message);
        invitation.resetUse();
        return notSubmitted();
    }

    private Content getMessageContent(Optional<Content> candidate) {
        Content content = candidate.orElseThrow(() -> new DrawEventException(ErrorCode.CONTENT_NOT_FOUND));
        if (!content.isMessageBox()) {
            throw new DrawEventException(ErrorCode.CONTENT_TYPE_INVALID);
        }
        return content;
    }

    private InvitationCode getInvitation(Content content, String rawCode) {
        return invitationCodeRepository.findByContentIdAndCode(content.getId(), InvitationCode.normalizeMessageCode(rawCode))
                .orElseThrow(() -> new DrawEventException(ErrorCode.CODE_NOT_FOUND));
    }

    private static boolean cannotStore(int cp) {
        return cp == 0 || (cp >= Character.MIN_SURROGATE && cp <= Character.MAX_SURROGATE);
    }

    private void validateBody(String body) {
        if (body == null || body.codePointCount(0, body.length()) > MAX_BODY_LENGTH
                || body.codePoints().anyMatch(ParticipantMessageService::cannotStore)
                || body.codePoints().allMatch(cp -> Character.getType(cp) == Character.SPACE_SEPARATOR
                        || EXTRA_TRIM_WHITESPACE.indexOf(cp) >= 0)) {
            throw new MessageEventException(ErrorCode.VALIDATION_FAILED, "body",
                    "공백으로만 이뤄지지 않은 1~300자의 유효한 메시지를 입력해주세요.");
        }
    }

    private void validateInvitation(InvitationCode invitation, OffsetDateTime now) {
        if (!invitation.isActive()) {
            throw new DrawEventException(ErrorCode.CODE_INACTIVE);
        }
        if (invitation.getExpiresAt() != null && !now.isBefore(invitation.getExpiresAt())) {
            throw new DrawEventException(ErrorCode.CODE_EXPIRED);
        }
        if (invitation.getAllowedDrawCount() != 1) {
            throw new DrawEventException(ErrorCode.CODE_NOT_FOUND);
        }
    }

    private void requireOpen(Content content, OffsetDateTime now) {
        switch (SubmissionStatus.at(content, now)) {
            case SCHEDULED -> throw new DrawEventException(ErrorCode.CONTENT_NOT_STARTED);
            case CLOSED -> throw new DrawEventException(ErrorCode.CONTENT_EXPIRED);
            case OPEN -> { }
        }
    }

    private Optional<Message> findMessage(InvitationCode invitation) {
        return messageRepository.findByContentIdAndInvitationCodeId(
                invitation.getContent().getId(), invitation.getId());
    }

    private static MessageSubmissionResponse submission(Message message, SubmissionStatus status) {
        return new MessageSubmissionResponse(true,
                status == SubmissionStatus.OPEN && message.getDrawnAt() == null, message.getId());
    }

    private static MessageSubmissionResponse notSubmitted() {
        return new MessageSubmissionResponse(false, false, null);
    }
}
