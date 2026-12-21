package com.luckydrop.api.domain.versus.entity;

import com.luckydrop.api.domain.versus.entity.VersusRules.Phase;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;
import java.util.UUID;

@Entity
@Table(name = "versus_matches")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class VersusMatch {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, unique = true)
    private UUID code = UUID.randomUUID();
    @Column(nullable = false)
    private Long contentId;
    private int roundNo;
    private int slotNo;
    @Column(length = 80)
    private String question;
    private Long aId;
    private Long bId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Phase phase = Phase.PENDING;
    private Long aCount;
    private Long bCount;
    private Long winnerId;
    private OffsetDateTime closedAt;

    public VersusMatch(Long contentId, int roundNo, int slotNo, String question, Long aId, Long bId) {
        this.contentId = contentId;
        this.roundNo = roundNo;
        this.slotNo = slotNo;
        this.question = question;
        this.aId = aId;
        this.bId = bId;
    }

    public void open() {
        phase = Phase.OPEN;
    }

    public void close(long a, long b, Long winner, OffsetDateTime now) {
        phase = Phase.CLOSED;
        aCount = a;
        bCount = b;
        winnerId = winner;
        closedAt = now;
    }

    public void bye() {
        phase = Phase.BYE;
        winnerId = aId;
    }

    public void invalidate() {
        phase = Phase.VOID;
    }

    public void placeWinner(int precedingSlot, Long winner) {
        if (precedingSlot % 2 == 0) {
            aId = winner;
        } else {
            bId = winner;
        }
    }
}
