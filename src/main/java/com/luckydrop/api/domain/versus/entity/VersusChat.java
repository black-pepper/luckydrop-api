package com.luckydrop.api.domain.versus.entity;

import com.luckydrop.api.domain.versus.entity.VersusRules.Side;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "versus_chats")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class VersusChat {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, unique = true)
    private UUID code = UUID.randomUUID();
    @Column(nullable = false)
    private Long contentId;
    @Column(nullable = false)
    private Long matchId;
    @Column(nullable = false)
    private Long invitationId;
    @Column(nullable = false)
    private UUID requestId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 1)
    private Side side;
    @Column(nullable = false, length = 80)
    private String body;
    @Column(nullable = false)
    private OffsetDateTime createdAt;
    private OffsetDateTime hiddenAt;

    public VersusChat(Long contentId, Long matchId, Long invitationId, UUID requestId,
                      Side side, String body, OffsetDateTime now) {
        this.contentId = contentId;
        this.matchId = matchId;
        this.invitationId = invitationId;
        this.requestId = requestId;
        this.side = side;
        this.body = body;
        this.createdAt = now;
    }

    public boolean hide(OffsetDateTime now) {
        if (hiddenAt != null) {
            return false;
        }
        hiddenAt = now;
        return true;
    }
}
