package com.luckydrop.api.domain.versus.entity;

import com.luckydrop.api.domain.versus.entity.VersusRules.Side;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.UUID;

@Entity
@Table(name = "versus_votes")
@IdClass(VersusVote.Key.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class VersusVote {
    @Id
    private Long matchId;
    @Id
    private Long invitationId;
    @Column(nullable = false)
    private Long contentId;
    @Enumerated(EnumType.STRING)
    @Column(length = 1)
    private Side side;
    private long voteVersion;
    @Column(nullable = false)
    private UUID lastRequestId;

    public VersusVote(Long matchId, Long invitationId, Long contentId) {
        this.matchId = matchId;
        this.invitationId = invitationId;
        this.contentId = contentId;
    }

    public void accept(Side side, UUID requestId) {
        this.side = side;
        this.lastRequestId = requestId;
        this.voteVersion++;
    }

    public record Key(Long matchId, Long invitationId) implements Serializable {
    }
}
