package com.luckydrop.api.domain.content.entity;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.domain.user.entity.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.SQLRestriction;

import java.time.OffsetDateTime;

@Entity
@Table(name = "contents")
@Getter
@NoArgsConstructor
@SQLRestriction("deleted_at IS NULL")
public class Content {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 100)
    private String code;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ContentType type;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private User user;

    @Column
    private String title;

    @Column
    private String description;

    @Column(name = "deleted_at")
    private OffsetDateTime deletedAt;

    @Column(name = "start_at")
    private OffsetDateTime startAt;

    @Column(name = "end_at")
    private OffsetDateTime endAt;

    public Content(String code, ContentType type, User user, String title, String description) {
        this.code = code;
        this.type = type;
        this.user = user;
        this.title = title;
        this.description = description;
    }

    public Content(String code, ContentType type, User user, String title, String description,
                   OffsetDateTime startAt, OffsetDateTime endAt) {
        this.code = code;
        this.type = type;
        this.user = user;
        this.title = title;
        this.description = description;
        this.startAt = startAt;
        this.endAt = endAt;
    }

    public void update(String title, String description,
                       OffsetDateTime startAt, OffsetDateTime endAt) {
        this.title = title;
        this.description = description;
        this.startAt = startAt;
        this.endAt = endAt;
    }

    public void delete() {
        this.deletedAt = OffsetDateTime.now();
    }

    public boolean isMessage() {
        return type == ContentType.MESSAGE;
    }

    public boolean isVersus() {
        return type == ContentType.VERSUS;
    }

    public void requireRewardType() {
        requireType(ContentType.DRAW);
    }

    public void requireType(ContentType expected) {
        if (type != expected) {
            throw new DrawEventException(ErrorCode.CONTENT_TYPE_INVALID);
        }
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    public boolean isOwnedBy(Long userId) {
        return user != null && user.getId().equals(userId);
    }

    public boolean isNotStartedAt(OffsetDateTime now) {
        return startAt != null && now.isBefore(startAt);
    }

    public boolean hasEndedAt(OffsetDateTime now) {
        return endAt != null && !now.isBefore(endAt);
    }
}
