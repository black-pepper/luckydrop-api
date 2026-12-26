package com.luckydrop.api.service;

import com.luckydrop.api.domain.content.policy.ContentLifecyclePolicy.Versus;
import com.luckydrop.api.domain.versus.entity.VersusGame;
import com.luckydrop.api.domain.versus.entity.VersusRules.Phase;
import com.luckydrop.api.domain.versus.entity.VersusRules.Status;
import com.luckydrop.api.domain.versus.repository.VersusRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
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
        return repository.dueGames(Versus.pauseCutoff(now), Versus.completeCutoff(now),
                Versus.retentionCandidateCutoff(now));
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
        Long contentId = repository.dueGame(contentCode, Versus.pauseCutoff(now), Versus.completeCutoff(now),
                Versus.retentionCandidateCutoff(now));
        if (contentId != null) {
            VersusGame game = repository.game(contentId, true);
            applyDeadlines(game, OffsetDateTime.now(clock));
        }
    }

    boolean applyDeadlines(VersusGame game, OffsetDateTime now) {
        long previousRevision = game.getRevision();
        var pauseAt = game.getStatus() == Status.IN_PROGRESS ? Versus.autoPauseAt(game.getLastActionAt(), now) : null;
        if (pauseAt != null) {
            game.pause(pauseAt);
            game.changeControl();
        }
        var completeAt = game.getStatus() == Status.PAUSED ? Versus.autoCompleteAt(game.getPausedAt(), now) : null;
        if (completeAt != null) {
            complete(game, completeAt);
            game.changeControl();
        }
        boolean expired = game.getStatus() == Status.COMPLETED && Versus.resultsExpired(game.getCompletedAt(), now);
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
}
