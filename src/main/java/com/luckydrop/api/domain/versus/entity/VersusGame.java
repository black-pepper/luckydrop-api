package com.luckydrop.api.domain.versus.entity;

import com.luckydrop.api.domain.versus.entity.VersusRules.Mode;
import com.luckydrop.api.domain.versus.entity.VersusRules.Status;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;

@Entity
@Table(name = "versus_games")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class VersusGame {
    @Id
    private Long contentId;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Mode mode;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status = Status.READY;
    private boolean lobbyOpen;
    private Long currentMatchId;
    private boolean chatEnabled = true;
    private long controlVersion;
    private long revision;
    private OffsetDateTime lastActionAt;
    private OffsetDateTime pausedAt;
    private OffsetDateTime completedAt;

    public VersusGame(Long contentId, Mode mode) {
        this.contentId = contentId;
        this.mode = mode;
    }

    public boolean canEnter(boolean admitted) {
        return switch (status) {
            case READY -> lobbyOpen;
            case IN_PROGRESS -> true;
            case PAUSED -> admitted;
            case COMPLETED -> false;
        };
    }

    public void lobby(boolean open) {
        lobbyOpen = open;
    }

    public void openMatch(Long matchId, OffsetDateTime now) {
        currentMatchId = matchId;
        status = Status.IN_PROGRESS;
        lobbyOpen = false;
        advanceClock(now);
    }

    public void advanceClock(OffsetDateTime now) {
        lastActionAt = now;
    }

    public void pause(OffsetDateTime now) {
        status = Status.PAUSED;
        pausedAt = now;
    }

    public void resume(OffsetDateTime now) {
        status = Status.IN_PROGRESS;
        pausedAt = null;
        advanceClock(now);
    }

    public void complete(OffsetDateTime now) {
        status = Status.COMPLETED;
        completedAt = now;
        pausedAt = null;
        lobbyOpen = false;
    }

    public void clearCurrentMatch() {
        currentMatchId = null;
    }

    public void changeChat(boolean enabled) {
        chatEnabled = enabled;
    }

    public void changeControl() {
        controlVersion++;
        changeRevision();
    }

    public void changeRevision() {
        revision++;
    }
}
