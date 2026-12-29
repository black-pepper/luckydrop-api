package com.luckydrop.api.service;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.domain.content.entity.Content;
import com.luckydrop.api.domain.content.entity.ContentType;
import com.luckydrop.api.domain.content.repository.ContentRepository;
import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import com.luckydrop.api.domain.invitationcode.repository.InvitationCodeRepository;
import com.luckydrop.api.domain.user.repository.UserRepository;
import com.luckydrop.api.domain.versus.entity.VersusGame;
import com.luckydrop.api.domain.versus.repository.VersusRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;

@Service
@RequiredArgsConstructor
public class VersusAccessService {
    private final ContentRepository contents;
    private final VersusRepository repository;
    private final InvitationCodeRepository invitations;
    private final ParticipantInvitationService participantInvitations;
    private final CurrentUserService currentUser;
    private final UserRepository users;

    public Content content(String code, boolean lock) {
        Content content = (lock ? contents.findByCodeForUpdate(code) : contents.findByCodeWithUser(code))
                .orElseThrow(() -> new DrawEventException(ErrorCode.CONTENT_NOT_FOUND));
        content.requireType(ContentType.VERSUS);
        return content;
    }

    public Content owned(String code, boolean lock) {
        Content content = content(code, lock);
        if (!currentUser.isContentOwner(content)) {
            throw new DrawEventException(ErrorCode.CONTENT_NOT_FOUND);
        }
        return content;
    }

    public void requireOwner(Content content, long ownerId) {
        if (!content.isOwnedBy(ownerId) || users.findById(ownerId).filter(user -> !user.isDeleted()).isEmpty()) {
            throw new DrawEventException(ErrorCode.CONTENT_NOT_FOUND);
        }
    }

    public VersusGame game(Content content, boolean lock) {
        VersusGame game = repository.game(content.getId(), lock);
        if (game == null) {
            throw new DrawEventException(ErrorCode.CONTENT_NOT_FOUND);
        }
        return game;
    }

    public InvitationCode invitation(Content content, String code, OffsetDateTime now) {
        return participantInvitations.getVersusInvitation(content, code, now);
    }

    public InvitationCode invitation(Content content, long invitationId, OffsetDateTime now) {
        var invitation = invitations.findByContentIdAndId(content.getId(), invitationId)
                .orElseThrow(() -> new DrawEventException(ErrorCode.CODE_NOT_FOUND));
        invitation.requireUsableAt(now);
        return invitation;
    }
}
