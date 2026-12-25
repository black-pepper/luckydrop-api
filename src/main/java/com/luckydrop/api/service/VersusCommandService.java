package com.luckydrop.api.service;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.common.exception.FieldValidationException;
import com.luckydrop.api.domain.content.entity.Content;
import com.luckydrop.api.domain.invitationcode.entity.InvitationCode;
import com.luckydrop.api.domain.versus.dto.VersusRequest;
import com.luckydrop.api.domain.versus.dto.VersusResponse;
import com.luckydrop.api.domain.versus.entity.*;
import com.luckydrop.api.domain.versus.entity.VersusRules.Mode;
import com.luckydrop.api.domain.versus.entity.VersusRules.Phase;
import com.luckydrop.api.domain.versus.entity.VersusRules.Side;
import com.luckydrop.api.domain.versus.entity.VersusRules.Status;
import com.luckydrop.api.domain.versus.repository.VersusRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.random.RandomGenerator;

@Service
@RequiredArgsConstructor
@Transactional(noRollbackFor = VersusDeadlineException.class)
public class VersusCommandService {
    private final Clock clock;
    private final RandomGenerator random;
    private final VersusRepository repository;
    private final VersusAccessService access;
    private final VersusLifecycleService lifecycle;
    private final VersusPresence presence;
    private final ApplicationEventPublisher events;

    public void createConfiguration(Content content, VersusRequest.CreateConfig config) {
        if (config == null || config.mode() == null) {
            throw new FieldValidationException("detail", "VS 게임 모드를 입력해 주세요.");
        }
        repository.insert(new VersusGame(content.getId(), config.mode()));
    }

    public VersusResponse.Config updateConfiguration(String code, VersusRequest.ConfigUpdate request) {
        var game = lock(access.owned(code, true));
        requireVersion(game, request.expectedControlVersion());
        requireEditable(game);
        if (game.getMode() != request.mode()) {
            throw new FieldValidationException("mode", "생성 후 게임 모드를 변경할 수 없습니다.");
        }
        repository.deleteConfiguration(game.getContentId());
        if (game.getMode() == Mode.BALANCE) {
            if (request.candidates() != null) {
                throw new FieldValidationException("questions", "밸런스 게임 질문을 한 개 이상 입력해 주세요.");
            }
            saveQuestions(game.getContentId(), request.questions());
        } else {
            if (request.questions() != null) {
                throw new FieldValidationException("candidates", "월드컵 후보를 두 명 이상 입력해 주세요.");
            }
            saveCandidates(game.getContentId(), request.candidates());
        }
        changed(game, true, null);
        return VersusQueryService.configuration(repository, game);
    }

    public void requireEditableContent(Content content) {
        var game = lock(content);
        requireEditable(game);
        changed(game, true, null);
    }

    public void contentDeleted(Content content) {
        var game = access.game(content, true);
        repository.deleteAdmissions(game.getContentId());
        changed(game, false, null);
    }

    public void contentAccessChanged(Content content) {
        var game = access.game(content, true);
        changed(game, false, null);
    }

    public VersusResponse.Control control(String code, VersusRequest.Control request) {
        var game = lock(access.owned(code, true));
        requireVersion(game, request.expectedControlVersion());
        VersusMatch current = repository.current(game);
        if (request.matchCode() != null) {
            require(current != null && current.getCode().equals(request.matchCode()));
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        switch (request.action()) {
            case OPEN_LOBBY -> {
                requireEditable(game);
                requireConfigured(game);
                game.lobby(true);
            }
            case CANCEL_LOBBY -> {
                require(game.getStatus() == Status.READY && game.isLobbyOpen());
                game.lobby(false);
                repository.deleteAdmissions(game.getContentId());
                presence.cancelOnCommit(game.getContentId());
            }
            case START -> start(game, now);
            case CLOSE -> {
                require(game.getStatus() == Status.IN_PROGRESS && request.matchCode() != null
                        && current != null && current.getPhase() == Phase.OPEN);
                close(game, current, now);
            }
            case NEXT -> {
                require(game.getStatus() == Status.IN_PROGRESS && request.matchCode() != null
                        && current != null && current.getPhase() == Phase.CLOSED);
                openNext(game, repository.matches(game.getContentId()), now);
            }
            case PAUSE -> {
                require(game.getStatus() == Status.IN_PROGRESS);
                game.pause(now);
            }
            case RESUME -> {
                require(game.getStatus() == Status.PAUSED);
                game.resume(now);
            }
            case COMPLETE -> {
                require(game.getStatus() == Status.PAUSED || (game.getStatus() == Status.IN_PROGRESS
                        && current != null && current.getPhase() == Phase.CLOSED
                        && repository.matches(game.getContentId()).stream().noneMatch(m -> m.getPhase() == Phase.PENDING)));
                lifecycle.complete(game, now);
            }
        }
        changed(game, true, null);
        return controlResponse(game);
    }

    public VersusResponse.Control chatSettings(String code, VersusRequest.ChatSettings request) {
        var game = lock(access.owned(code, true));
        requireVersion(game, request.expectedControlVersion());
        require(game.getStatus() != Status.COMPLETED);
        game.changeChat(request.enabled());
        changed(game, true, null);
        return controlResponse(game);
    }

    public void hideChat(String code, UUID chatCode, VersusRequest.HideChat request) {
        if (!request.hidden()) {
            throw new FieldValidationException("hidden", "채팅을 숨기려면 true를 입력해 주세요.");
        }
        var game = lock(access.owned(code, true));
        var chat = repository.chat(game.getContentId(), chatCode);
        if (chat == null) {
            throw new DrawEventException(ErrorCode.VERSUS_CHAT_NOT_FOUND);
        }
        if (chat.hide(OffsetDateTime.now(clock))) {
            changed(game, false, null);
        }
    }

    public record Admission(long contentId, long invitationId) {
    }

    public Admission reserveAdmission(String code, String invitationCode, UUID connectionId) {
        var participant = lockParticipant(code, invitationCode);
        long contentId = participant.game().getContentId();
        long invitationId = participant.invitation().getId();
        requireAdmissionAllowed(participant.game(), repository.admitted(contentId, invitationId));
        presence.reserve(connectionId, contentId, invitationId);
        return new Admission(contentId, invitationId);
    }

    public void confirmAdmission(String code, String invitationCode, UUID connectionId) {
        var participant = lockParticipant(code, invitationCode);
        long contentId = participant.game().getContentId();
        long invitationId = participant.invitation().getId();
        boolean admitted = repository.admitted(contentId, invitationId);
        requireAdmissionAllowed(participant.game(), admitted);
        require(presence.activateOnCommit(connectionId, contentId, invitationId));
        if (!admitted) {
            repository.insert(new VersusAdmission(contentId, invitationId));
        }
    }

    private void requireAdmissionAllowed(VersusGame game, boolean admitted) {
        require(game.getStatus() == Status.IN_PROGRESS || (game.getStatus() == Status.READY && game.isLobbyOpen())
                || (game.getStatus() == Status.PAUSED && admitted));
    }

    public VersusResponse.Vote vote(String code, String invitationCode, UUID matchCode, VersusRequest.Vote request) {
        var participant = lockParticipant(code, invitationCode);
        var game = participant.game();
        var invitation = participant.invitation();
        long contentId = game.getContentId();
        require(repository.admitted(contentId, invitation.getId()));
        VersusMatch match = openMatch(game, matchCode);
        var sides = repository.sides(match);
        Long optionId = sides.optionId(request.side());
        require(request.side() == null || optionId != null);
        VersusVote vote = repository.vote(match.getId(), invitation.getId());
        if (vote != null && request.requestId().equals(vote.getLastRequestId())) {
            require(Objects.equals(vote.getOptionId(), optionId) && vote.getVoteVersion() - 1 == request.expectedVoteVersion());
            return voteResponse(vote, sides.sideOf(vote.getOptionId()), game);
        }
        require((vote == null ? 0L : vote.getVoteVersion()) == request.expectedVoteVersion());
        if (vote == null) {
            vote = new VersusVote(match.getId(), invitation.getId(), contentId);
            vote.accept(optionId, request.requestId());
            repository.insert(vote);
        } else {
            vote.accept(optionId, request.requestId());
        }
        changed(game, false, invitation.getId());
        return voteResponse(vote, sides.sideOf(vote.getOptionId()), game);
    }

    public VersusResponse.ChatAccepted chat(String code, String invitationCode, UUID matchCode, VersusRequest.Chat request) {
        var participant = lockParticipant(code, invitationCode);
        var game = participant.game();
        var invitation = participant.invitation();
        long contentId = game.getContentId();
        OffsetDateTime now = participant.at();
        String body = validText(request.body(), 80, "body");
        VersusChat existing = repository.receipt(invitation.getId(), request.requestId());
        if (existing != null) {
            VersusMatch target = repository.match(contentId, matchCode);
            require(target != null && existing.getMatchId().equals(target.getId()) && existing.getBody().equals(body));
            return chatResponse(existing, game);
        }
        require(repository.admitted(contentId, invitation.getId()) && game.isChatEnabled());
        VersusMatch match = openMatch(game, matchCode);
        VersusVote vote = repository.vote(match.getId(), invitation.getId());
        require(vote != null && vote.getOptionId() != null);
        OffsetDateTime last = repository.lastChat(invitation.getId());
        if (last != null && now.isBefore(last.plusSeconds(3))) {
            OffsetDateTime retryAt = last.plusSeconds(3);
            long retryAfter = Duration.between(now, retryAt).minusNanos(1).toSeconds() + 1;
            throw new DrawEventException(ErrorCode.VERSUS_CHAT_RATE_LIMIT, retryAfter, "retryAt", retryAt.toString());
        }
        VersusChat chat = repository.insert(new VersusChat(contentId, match.getId(), invitation.getId(),
                request.requestId(), vote.getOptionId(), body, now));
        game.changeRevision();
        events.publishEvent(new VersusChanged(contentId, invitation.getId(), true));
        return chatResponse(chat, game);
    }

    public static String title(String value) {
        return text(value, 60, "title");
    }

    private void saveQuestions(long id, List<VersusRequest.Question> questions) {
        if (questions == null || questions.isEmpty()) {
            throw new FieldValidationException("questions", "밸런스 게임 질문을 한 개 이상 입력해 주세요.");
        }
        for (int i = 0; i < questions.size(); i++) {
            var item = questions.get(i);
            String field = "questions[" + i + "]";
            if (item == null) {
                throw new FieldValidationException(field, "질문과 선택지를 입력해 주세요.");
            }
            String question = text(item.question(), 80, field + ".question");
            String a = text(item.a(), 40, field + ".a");
            String b = text(item.b(), 40, field + ".b");
            if (a.equals(b)) {
                throw new FieldValidationException(field + ".b", "서로 다른 선택지를 입력해 주세요.");
            }
            var left = repository.insert(new VersusOption(id, i * 2, a));
            var right = repository.insert(new VersusOption(id, i * 2 + 1, b));
            var match = repository.insert(new VersusMatch(id, 1, i, question));
            assign(match, left.getId(), 0);
            assign(match, right.getId(), 1);
        }
    }

    private void saveCandidates(long id, List<String> candidates) {
        if (candidates == null || candidates.size() < 2) {
            throw new FieldValidationException("candidates", "월드컵 후보를 두 명 이상 입력해 주세요.");
        }
        for (int i = 0; i < candidates.size(); i++) {
            String label = text(candidates.get(i), 40, "candidates[" + i + "]");
            repository.insert(new VersusOption(id, i, label));
        }
    }

    private void requireConfigured(VersusGame game) {
        require(switch (game.getMode()) {
            case BALANCE -> repository.hasQuestions(game.getContentId());
            case WORLD_CUP -> repository.hasEnoughCandidates(game.getContentId());
        });
    }

    private void start(VersusGame game, OffsetDateTime now) {
        require(game.getStatus() == Status.READY && game.isLobbyOpen());
        requireConfigured(game);
        long id = game.getContentId();
        if (!repository.hasValidParticipant(id, presence.participants(id), now)) {
            throw new DrawEventException(ErrorCode.VERSUS_PARTICIPANT_REQUIRED);
        }
        List<VersusMatch> schedule;
        if (game.getMode() == Mode.WORLD_CUP) {
            var seeds = VersusBracket.seed(id, repository.options(id).stream().map(VersusOption::getId).toList(), random);
            schedule = seeds.stream().map(seed -> repository.insert(seed.match())).toList();
            for (var seed : seeds) {
                assign(seed.match(), seed.a(), 0);
                assign(seed.match(), seed.b(), 1);
                if (seed.bye()) {
                    seed.match().bye(seed.a());
                }
            }
        } else {
            schedule = repository.matches(id);
        }
        openNext(game, schedule, now);
    }

    private void openNext(VersusGame game, List<VersusMatch> schedule, OffsetDateTime now) {
        VersusMatch next = schedule.stream().filter(m -> m.getPhase() == Phase.PENDING).findFirst().orElse(null);
        require(next != null);
        var sides = repository.sides(next);
        require(sides.a() != null && sides.b() != null);
        next.open();
        game.openMatch(next.getId(), now);
    }

    private void close(VersusGame game, VersusMatch current, OffsetDateTime now) {
        var sides = repository.sides(current);
        require(sides.a() != null && sides.b() != null);
        var counts = repository.counts(current.getId());
        Long winner = null;
        if (game.getMode() == Mode.WORLD_CUP) {
            if (counts.a() == counts.b()) {
                throw new DrawEventException(ErrorCode.VERSUS_TIE);
            }
            winner = counts.a() > counts.b() ? sides.a().getOptionId() : sides.b().getOptionId();
            if (current.getRoundNo() > 2) {
                var next = repository.slot(game.getContentId(), current.getRoundNo() / 2, current.getSlotNo() / 2);
                assign(next, winner, current.getSlotNo() % 2);
            }
        }
        sides.a().confirm(counts.a());
        sides.b().confirm(counts.b());
        current.close(winner, now);
        repository.deleteVotesForMatch(current.getId());
        game.advanceClock(now);
    }

    private void assign(VersusMatch match, Long optionId, int ordinal) {
        if (optionId != null) {
            repository.insert(new VersusMatchOption(match, optionId, ordinal));
        }
    }

    private VersusMatch openMatch(VersusGame game, UUID code) {
        var match = repository.current(game);
        require(game.getStatus() == Status.IN_PROGRESS && match != null
                && match.getPhase() == Phase.OPEN && match.getCode().equals(code));
        return match;
    }

    private VersusGame lock(Content content) {
        var game = access.game(content, true);
        checkDeadlines(game, OffsetDateTime.now(clock));
        return game;
    }

    private record ParticipantCommand(VersusGame game, InvitationCode invitation, OffsetDateTime at) {
    }

    private ParticipantCommand lockParticipant(String code, String invitationCode) {
        Content content = access.content(code, true);
        VersusGame game = access.game(content, true);
        OffsetDateTime now = OffsetDateTime.now(clock);
        InvitationCode invitation = access.invitation(content, invitationCode, now);
        checkDeadlines(game, now);
        return new ParticipantCommand(game, invitation, now);
    }

    private void checkDeadlines(VersusGame game, OffsetDateTime now) {
        if (lifecycle.applyDeadlines(game, now)) {
            throw new VersusDeadlineException();
        }
    }

    private void changed(VersusGame game, boolean control, Long invitationId) {
        if (control) {
            game.changeControl();
        } else {
            game.changeRevision();
        }
        events.publishEvent(new VersusChanged(game.getContentId(), invitationId));
    }

    private void requireVersion(VersusGame game, long expected) {
        require(game.getControlVersion() == expected);
    }

    private void requireEditable(VersusGame game) {
        require(game.getStatus() == Status.READY && !game.isLobbyOpen());
    }

    private void require(boolean condition) {
        if (!condition) {
            throw new DrawEventException(ErrorCode.VERSUS_CONFLICT);
        }
    }

    private VersusResponse.Control controlResponse(VersusGame game) {
        var current = repository.current(game);
        return new VersusResponse.Control(game.getControlVersion(), game.getRevision(), game.getStatus(),
                current == null ? null : current.getCode());
    }

    private VersusResponse.Vote voteResponse(VersusVote vote, Side side, VersusGame game) {
        return new VersusResponse.Vote(side, vote.getVoteVersion(), vote.getLastRequestId(), game.getRevision());
    }

    private VersusResponse.ChatAccepted chatResponse(VersusChat chat, VersusGame game) {
        return new VersusResponse.ChatAccepted(chat.getCode(), chat.getCreatedAt(), game.getRevision());
    }

    private static String text(String value, int max, String field) {
        return validText(value == null ? null : value.strip(), max, field);
    }

    private static String validText(String value, int max, String field) {
        if (value == null || value.isBlank() || value.codePointCount(0, value.length()) > max || value.indexOf(0) != -1) {
            throw new FieldValidationException(field, "1~" + max + "자로 입력해 주세요.");
        }
        return value;
    }
}
