package com.luckydrop.api.domain.message.entity;

import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;

@Entity
@Table(name = "messages", uniqueConstraints = @UniqueConstraint(
        name = "messages_invitation_code_id_key", columnNames = "invitation_code_id"))
@Getter
@NoArgsConstructor
public class Message {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "content_id", nullable = false, updatable = false)
    private Long contentId;

    @Column(name = "invitation_code_id", nullable = false, updatable = false)
    private Long invitationCodeId;

    @Column(columnDefinition = "text")
    private String body;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @Column(name = "drawn_at")
    private OffsetDateTime drawnAt;

    @Column(name = "deleted_at")
    private OffsetDateTime deletedAt;

    public Message(InvitationCode invitation, String body, OffsetDateTime now) {
        this.contentId = invitation.getContent().getId();
        this.invitationCodeId = invitation.getId();
        this.body = body;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void draw(OffsetDateTime now) {
        drawnAt = now;
        updatedAt = now;
    }

    public void delete(OffsetDateTime now) {
        body = null;
        deletedAt = now;
        updatedAt = now;
    }
}
