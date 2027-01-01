package com.luckydrop.api.domain.invitationcode.entity;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.common.exception.FieldValidationException;
import com.luckydrop.api.domain.content.entity.Content;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.regex.Pattern;

@Entity
@Table(
        name = "invitation_codes",
        uniqueConstraints = {
                @UniqueConstraint(name = "invitation_codes_content_id_code_key", columnNames = {"content_id", "code"}),
                @UniqueConstraint(name = "invitation_codes_id_content_id_key", columnNames = {"id", "content_id"})
        }
)
@Getter
@NoArgsConstructor
@SQLRestriction("deleted_at IS NULL")
public class InvitationCode {

    public static final String CODE_FORMAT = "앞뒤 공백 제거 후 영문, 숫자, 밑줄, 하이픈 1~100자. 영문은 대문자로 정규화한다.";
    private static final Pattern CODE_PATTERN = Pattern.compile("[A-Za-z0-9_-]{1,100}");

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String code;

    @Column(nullable = false)
    private String name;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "content_id", nullable = false)
    private Content content;

    @Column(name = "allowed_draw_count", nullable = false)
    private int allowedDrawCount;

    @Column(name = "used_draw_count", nullable = false)
    private int usedDrawCount;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "expires_at")
    private OffsetDateTime expiresAt;

    @Column(name = "last_used_at")
    private OffsetDateTime lastUsedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @Column(name = "deleted_at")
    private OffsetDateTime deletedAt;

    public InvitationCode(String code, String name, Content content, int allowedDrawCount, OffsetDateTime expiresAt) {
        this.code = code;
        this.name = name;
        this.content = content;
        this.allowedDrawCount = allowedDrawCount;
        this.expiresAt = expiresAt;
        this.active = true;
        this.usedDrawCount = 0;
    }

    public void update(String name, int allowedDrawCount, OffsetDateTime expiresAt, boolean active) {
        this.name = name;
        this.allowedDrawCount = allowedDrawCount;
        this.expiresAt = expiresAt;
        this.active = active;
    }

    public static String normalizeCode(String code) {
        return normalizeCode(code, "invitationCode");
    }

    public static String normalizeCode(String code, String field) {
        String stripped = code == null ? "" : code.strip();
        if (!CODE_PATTERN.matcher(stripped).matches()) {
            throw new FieldValidationException(field, CODE_FORMAT);
        }
        return stripped.toUpperCase(Locale.ROOT);
    }

    public void resetUse() {
        usedDrawCount = 0;
        lastUsedAt = null;
    }

    public void delete() {
        this.deletedAt = OffsetDateTime.now();
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    public void requireUsableAt(OffsetDateTime now) {
        if (!active) {
            throw new DrawEventException(ErrorCode.CODE_INACTIVE);
        }
        if (expiresAt != null && (now.isAfter(expiresAt) || ((content.isMessage() || content.isVersus()) && now.isEqual(expiresAt)))) {
            throw new DrawEventException(ErrorCode.CODE_EXPIRED);
        }
    }

    public int getRemainingCount() {
        return Math.max(allowedDrawCount - usedDrawCount, 0);
    }

    public boolean hasNoRemaining() {
        return getRemainingCount() <= 0;
    }

    public void use() {
        use(OffsetDateTime.now());
    }

    public void use(OffsetDateTime now) {
        if (hasNoRemaining()) {
            throw new DrawEventException(ErrorCode.INVITATION_CODE_USAGE_EXCEEDED);
        }
        this.usedDrawCount++;
        this.lastUsedAt = now;
    }
}
