package com.luckydrop.api.service;

import com.luckydrop.api.domain.versus.entity.VersusGame;
import com.luckydrop.api.domain.versus.entity.VersusRules.Phase;
import com.luckydrop.api.domain.versus.entity.VersusRules.Status;
import com.luckydrop.api.domain.versus.repository.VersusRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Month;
import java.time.OffsetDateTime;
import java.util.List;

@Service
@RequiredArgsConstructor
public class VersusLifecycleService {
    private final Clock clock;
    private final VersusRepository repository;
    private final ApplicationEventPublisher events;

    @Transactional(readOnly = true)
    public List<Long> due(OffsetDateTime now) {
        return repository.dueGames(now.minusHours(24), now.minusDays(30), retentionCandidateCutoff(now));
    }

    @Transactional
    public void reconcile(long contentId) {
        VersusGame game = repository.game(contentId, true);
        if (game != null) {
            applyDeadlines(game, OffsetDateTime.now(clock));
        }
    }

    @Transactional
    public void reconcile(String contentCode) {
        OffsetDateTime now = OffsetDateTime.now(clock);
        Long contentId = repository.dueGame(contentCode, now, retentionCandidateCutoff(now));
        if (contentId != null) {
            VersusGame game = repository.game(contentId, true);
            applyDeadlines(game, OffsetDateTime.now(clock));
        }
    }

    boolean applyDeadlines(VersusGame game, OffsetDateTime now) {
        long previousRevision = game.getRevision();
        if (game.getStatus() == Status.IN_PROGRESS && !now.isBefore(game.getLastActionAt().plusHours(24))) {
            game.pause(game.getLastActionAt().plusHours(24));
            game.changeControl();
        }
        if (game.getStatus() == Status.PAUSED && !now.isBefore(game.getPausedAt().plusDays(30))) {
            complete(game, game.getPausedAt().plusDays(30));
            game.changeControl();
        }
        boolean expired = game.getStatus() == Status.COMPLETED && !now.isBefore(resultExpiresAt(game));
        if (expired && repository.hasRetainedData(game.getContentId())) {
            game.clearCurrentMatch();
            repository.flush();
            repository.purge(game.getContentId());
            game.changeRevision();
        }
        if (previousRevision != game.getRevision()) {
            events.publishEvent(new VersusChanged(game.getContentId()));
            return true;
        }
        return false;
    }

    void complete(VersusGame game, OffsetDateTime at) {
        var matches = repository.matches(game.getContentId());
        for (var match : matches) {
            if (match.getPhase() == Phase.PENDING || match.getPhase() == Phase.OPEN) {
                if (match.getPhase() == Phase.OPEN) {
                    repository.deleteVotesForMatch(match.getId());
                }
                match.invalidate();
            }
        }
        game.complete(at);
    }

    private OffsetDateTime retentionCandidateCutoff(OffsetDateTime now) {
        OffsetDateTime cutoff = now.minusYears(2);
        // Calendar addition and subtraction differ at leap day. Recheck the exact expiry under the lock.
        if (now.getMonth() == Month.FEBRUARY && (now.getDayOfMonth() == 29
                || (now.getDayOfMonth() == 28 && cutoff.toLocalDate().isLeapYear()))) {
            return cutoff.plusDays(1);
        }
        return cutoff;
    }

    static OffsetDateTime resultExpiresAt(VersusGame game) {
        return game.getCompletedAt().plusYears(2);
    }

}
