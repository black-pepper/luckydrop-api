package com.luckydrop.api.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.common.exception.FieldValidationException;
import com.luckydrop.api.config.VersusChatProperties;
import com.luckydrop.api.domain.content.policy.ContentLifecyclePolicy.Versus;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class VersusQueryService {
    private static final int MODERATION_CHAT_LIMIT = 100;
    private static final int CHAT_PAGE_SIZE = 30;

    private final VersusAccessService access;
    private final VersusRepository repository;
    private final Clock clock;
    private final VersusPresence presence;
    private final VersusChatProperties chatProperties;
    private final Cache<Long, ParticipantView> participantViews = Caffeine.newBuilder()
            .maximumSize(256).expireAfterAccess(Duration.ofMinutes(1)).build();

    public VersusResponse.Invitation verify(String code, String invitationCode) {
        var content = access.content(code, false);
        var invitation = access.invitation(content, invitationCode, now());
        var game = access.game(content, false);
        return new VersusResponse.Invitation(game.getMode(), game.getStatus(), game.isLobbyOpen(), invitation.getName());
    }

    public VersusResponse.Config configuration(String code) {
        return configuration(repository, access.game(access.owned(code, false), false));
    }

    static VersusResponse.Config configuration(VersusRepository repository, VersusGame game) {
        var options = repository.options(game.getContentId());
        if (game.getMode() == Mode.WORLD_CUP) {
            return new VersusResponse.Config(game.getControlVersion(), game.getMode(), null,
                    options.stream().map(VersusOption::getLabel).toList());
        }
        Map<Long, String> labels = labels(options);
        var assignments = repository.assignments(game.getContentId());
        var questions = repository.matches(game.getContentId()).stream().map(match -> {
            var sides = sides(assignments, match);
            return new VersusRequest.Question(match.getQuestion(), labels.get(sides.optionId(Side.A)),
                    labels.get(sides.optionId(Side.B)));
        }).toList();
        return new VersusResponse.Config(game.getControlVersion(), game.getMode(), questions, null);
    }

    public VersusResponse.HostState host(String code) {
        return host(access.game(access.owned(code, false), false));
    }

    public VersusResponse.MainState main(String code) {
        return main(access.game(access.owned(code, false), false));
    }

    public VersusResponse.ParticipantState participant(String code, String invitationCode) {
        var content = access.content(code, false);
        var game = access.game(content, false);
        var invitation = access.invitation(content, invitationCode, now());
        requireParticipantRead(game, invitation);
        return participant(game, invitation);
    }

    public record Viewer(String contentCode, long contentId, Screen screen, long viewerId, UUID connectionId) {
    }

    public enum Screen { HOST, MAIN, PARTICIPANT }

    public Viewer managerViewer(String code, Screen screen) {
        var content = access.owned(code, false);
        var game = access.game(content, false);
        requireStreamOpen(game);
        return new Viewer(code, content.getId(), screen, content.getUser().getId(), UUID.randomUUID());
    }

    public record Snapshot(long revision, boolean complete, VersusResponse.State state) {
    }

    public Snapshot snapshot(Viewer viewer, long seenRevision, boolean refresh) {
        return snapshot(viewer, seenRevision, refresh, false);
    }

    public Snapshot initialParticipantSnapshot(Viewer viewer) {
        return snapshot(viewer, -1, true, true);
    }

    private Snapshot snapshot(Viewer viewer, long seenRevision, boolean refresh, boolean pendingAdmission) {
        var content = access.content(viewer.contentCode(), false);
        var game = access.game(content, false);
        InvitationCode invitation = null;
        if (viewer.screen() == Screen.PARTICIPANT) {
            invitation = access.invitation(content, viewer.viewerId(), now());
            if (!presence.registered(viewer.connectionId())) {
                throw new DrawEventException(ErrorCode.VERSUS_CONFLICT);
            }
            boolean admitted = (!pendingAdmission || game.getStatus() == Status.PAUSED)
                    && repository.admitted(game.getContentId(), invitation.getId());
            if ((!pendingAdmission && !admitted)
                    || (game.getStatus() != Status.COMPLETED && !game.canEnter(admitted))) {
                throw new DrawEventException(ErrorCode.VERSUS_CONFLICT);
            }
        } else {
            access.requireOwner(content, viewer.viewerId());
        }
        long revision = game.getRevision();
        boolean complete = game.getStatus() == Status.COMPLETED;
        if (!refresh || revision <= seenRevision) {
            return new Snapshot(revision, complete, null);
        }
        var state = switch (viewer.screen()) {
            case HOST -> host(game);
            case MAIN -> main(game);
            case PARTICIPANT -> participant(game, invitation);
        };
        return new Snapshot(revision, complete, state);
    }

    public void requireStreamOpen(VersusGame game) {
        if (game.getStatus() == Status.COMPLETED) {
            throw new DrawEventException(ErrorCode.VERSUS_CONFLICT);
        }
    }

    public VersusResponse.Results hostResults(String code) {
        return results(access.game(access.owned(code, false), false));
    }

    public VersusResponse.Results participantResults(String code, String invitationCode) {
        var content = access.content(code, false);
        access.invitation(content, invitationCode, now());
        return results(access.game(content, false));
    }

    public VersusResponse.ChatReceipt receipt(String code, String invitationCode, UUID requestId) {
        var content = access.content(code, false);
        var invitation = access.invitation(content, invitationCode, now());
        var game = access.game(content, false);
        requireRetained(game);
        return new VersusResponse.ChatReceipt(repository.receipt(invitation.getId(), requestId) != null);
    }

    public VersusResponse.ChatPage hostChats(String code, UUID matchCode, Side side, UUID cursor) {
        var game = access.game(access.owned(code, false), false);
        requireRetained(game);
        return chatPage(game, matchCode, side, cursor);
    }

    public VersusResponse.ParticipantChatPage participantChats(String code, String invitationCode, UUID matchCode,
                                                              Side side, UUID cursor, Integer limit) {
        var content = access.content(code, false);
        var invitation = access.invitation(content, invitationCode, now());
        var game = access.game(content, false);
        requireParticipantRead(game, invitation);
        requireRetained(game);

        var match = repository.current(game);
        if (game.getStatus() == Status.COMPLETED && side != null) {
            // Completed games retain the existing, explicitly side-scoped results history.
            match = repository.match(game.getContentId(), matchCode);
        }
        if (match == null || !match.getCode().equals(matchCode) || !hasPublicChats(match)) {
            throw new DrawEventException(ErrorCode.VERSUS_MATCH_NOT_FOUND);
        }
        if (limit != null && limit < 1) {
            throw new FieldValidationException("limit", "채팅 조회 개수는 1 이상이어야 합니다.");
        }
        int pageSize = limit == null ? chatProperties.pageSize() : Math.min(limit, chatProperties.maxPageSize());
        var sides = repository.sides(match);
        Long optionId = sides.optionId(side);
        var anchor = cursor == null ? null : repository.chat(game.getContentId(), cursor);
        if (cursor != null && (anchor == null || !match.getId().equals(anchor.getMatchId())
                || (side != null && !optionId.equals(anchor.getOptionId())))) {
            throw new DrawEventException(ErrorCode.VERSUS_CHAT_NOT_FOUND);
        }
        var rows = repository.participantChats(match.getId(), optionId, anchor, pageSize + 1);
        var items = rows.subList(0, Math.min(pageSize, rows.size()));
        return new VersusResponse.ParticipantChatPage(chats(items, row -> sides.sideOf(row.getOptionId())),
                rows.size() > pageSize ? items.getLast().getCode() : null, game.getRevision());
    }

    private void requireParticipantRead(VersusGame game, InvitationCode invitation) {
        if (game.getStatus() == Status.PAUSED && !repository.admitted(game.getContentId(), invitation.getId())) {
            throw new DrawEventException(ErrorCode.VERSUS_CONFLICT);
        }
    }

    private boolean hasPublicChats(VersusMatch match) {
        return match.getPhase() == Phase.OPEN || match.getPhase() == Phase.CLOSED;
    }

    private VersusResponse.HostState host(VersusGame game) {
        var current = repository.current(game);
        var assignments = repository.assignments(game.getContentId());
        var schedule = views(game, repository.matches(game.getContentId()), assignments);
        var moderation = current != null && current.getPhase() == Phase.OPEN
                ? moderationChats(current.getId()) : List.<VersusResponse.ModerationChat>of();
        return new VersusResponse.HostState(game.getMode(), game.getStatus(), game.isLobbyOpen(), game.isChatEnabled(),
                game.getRevision(), game.getControlVersion(), code(current), schedule, moderation, tally(current, sides(assignments, current)),
                game.getLastActionAt(), game.getPausedAt(), game.getCompletedAt());
    }

    private VersusResponse.MainState main(VersusGame game) {
        var current = repository.current(game);
        var sides = repository.sides(current);
        VersusResponse.LiveSide aLive = null;
        VersusResponse.LiveSide bLive = null;
        List<VersusResponse.Chat> aChats = null;
        List<VersusResponse.Chat> bChats = null;
        if (current != null && (current.getPhase() == Phase.OPEN || current.getPhase() == Phase.CLOSED)) {
            aChats = chats(repository.visibleChats(current.getId(), sides.optionId(Side.A), null, 3), row -> Side.A);
            bChats = chats(repository.visibleChats(current.getId(), sides.optionId(Side.B), null, 3), row -> Side.B);
            if (current.getPhase() == Phase.OPEN) {
                var votes = liveVotes(current);
                aLive = votes.a();
                bLive = votes.b();
            }
        }
        return new VersusResponse.MainState(game.getMode(), game.getStatus(), game.isLobbyOpen(),
                game.isChatEnabled(), game.getRevision(), code(current), view(current, sides), aLive, bLive,
                aChats, bChats, tally(current, sides));
    }

    private VersusResponse.LiveSide liveSide(List<VersusRepository.Nickname> names, Side side) {
        List<String> nicknames = names.stream().filter(name -> name.side() == side)
                .map(VersusRepository.Nickname::name).toList();
        return new VersusResponse.LiveSide(nicknames.size(), nicknames);
    }

    private record LiveVotes(VersusResponse.LiveSide a, VersusResponse.LiveSide b) {
    }

    private LiveVotes liveVotes(VersusMatch match) {
        var names = repository.liveNicknames(match.getId());
        return new LiveVotes(liveSide(names, Side.A), liveSide(names, Side.B));
    }

    private record ParticipantView(long revision, UUID matchCode, Long matchId, Long aOptionId, Long bOptionId,
                                   VersusResponse.Match match, LiveVotes votes, VersusResponse.Tally finalTally,
                                   VersusResponse.ChatWindow chatWindow) {
        Side sideOf(VersusVote vote) {
            if (vote == null || vote.getOptionId() == null) {
                return null;
            }
            if (Objects.equals(aOptionId, vote.getOptionId())) {
                return Side.A;
            }
            return Objects.equals(bOptionId, vote.getOptionId()) ? Side.B : null;
        }
    }

    private VersusResponse.ParticipantState participant(VersusGame game, InvitationCode invitation) {
        long revision = game.getRevision();
        // The cache holds detached public data only. Its revision must match this transaction's database snapshot.
        var shared = participantViews.asMap().compute(game.getContentId(), (id, existing) ->
                existing == null || existing.revision() < revision ? participantView(game) : existing);
        var view = shared.revision() == revision ? shared : participantView(game);
        var votes = view.votes();
        var vote = votes == null ? null : repository.vote(view.matchId(), invitation.getId());
        return new VersusResponse.ParticipantState(game.getMode(), game.getStatus(), game.isLobbyOpen(),
                game.isChatEnabled(), revision, view.matchCode(), view.match(),
                votes == null ? null : tally(votes.a().count(), votes.b().count()),
                votes == null ? null : votes.a(), votes == null ? null : votes.b(), view.finalTally(), view.chatWindow(),
                invitation.getName(), view.sideOf(vote), vote == null ? 0 : vote.getVoteVersion(),
                vote == null ? null : vote.getLastRequestId());
    }

    private ParticipantView participantView(VersusGame game) {
        var match = repository.current(game);
        var sides = repository.sides(match);
        var votes = match != null && match.getPhase() == Phase.OPEN ? liveVotes(match) : null;
        VersusResponse.ChatWindow window = null;
        if (match != null && hasPublicChats(match)) {
            long total = repository.visibleChatCount(match.getId());
            int size = chatProperties.snapshotSize();
            var rows = repository.participantChats(match.getId(), null, null, size);
            window = new VersusResponse.ChatWindow(chats(rows, row -> sides.sideOf(row.getOptionId())),
                    total, total > rows.size() ? rows.getLast().getCode() : null);
        }
        return new ParticipantView(game.getRevision(), code(match), match == null ? null : match.getId(),
                sides.optionId(Side.A), sides.optionId(Side.B), view(match, sides), votes, tally(match, sides), window);
    }

    private VersusResponse.Results results(VersusGame game) {
        requireResults(game);
        var matches = repository.matches(game.getContentId());
        var assignments = repository.assignments(game.getContentId());
        var views = views(game, matches, assignments);
        List<VersusResponse.FinalMatch> results = new ArrayList<>();
        String champion = null;
        for (int i = 0; i < matches.size(); i++) {
            var match = matches.get(i);
            if (match.getPhase() != Phase.CLOSED && match.getPhase() != Phase.BYE) {
                continue;
            }
            var view = views.get(i);
            var sides = sides(assignments, match);
            Side winningSide = sides.sideOf(match.getWinnerId());
            results.add(new VersusResponse.FinalMatch(view, tally(match, sides), winningSide));
            if (match.getRoundNo() == 2 && winningSide != null) {
                champion = winningSide == Side.A ? view.a() : view.b();
            }
        }
        Integer bracketSize = game.getMode() == Mode.WORLD_CUP && !matches.isEmpty() ? matches.getFirst().getRoundNo() : null;
        return new VersusResponse.Results(game.getMode(), game.getCompletedAt(),
                Versus.resultExpiresAt(game.getCompletedAt()), results, bracketSize, champion);
    }

    private VersusResponse.ChatPage chatPage(VersusGame game, UUID matchCode, Side side, UUID cursor) {
        var match = repository.match(game.getContentId(), matchCode);
        if (match == null || match.getPhase() != Phase.CLOSED) {
            throw new DrawEventException(ErrorCode.VERSUS_MATCH_NOT_FOUND);
        }
        Long optionId = repository.sides(match).optionId(side);
        var anchor = cursor == null ? null : repository.chat(game.getContentId(), cursor);
        if (cursor != null && (anchor == null || !match.getId().equals(anchor.getMatchId())
                || !anchor.getOptionId().equals(optionId))) {
            throw new DrawEventException(ErrorCode.VERSUS_CHAT_NOT_FOUND);
        }
        var page = repository.visibleChats(match.getId(), optionId, anchor == null ? null : anchor.getId(), CHAT_PAGE_SIZE + 1);
        boolean hasPrevious = page.size() > CHAT_PAGE_SIZE;
        var items = page.subList(0, Math.min(CHAT_PAGE_SIZE, page.size()));
        return new VersusResponse.ChatPage(chats(items, row -> side), hasPrevious ? items.getLast().getCode() : null);
    }

    private List<VersusResponse.ModerationChat> moderationChats(long matchId) {
        var rows = repository.moderationChats(matchId, MODERATION_CHAT_LIMIT);
        var authors = chatAuthors(rows);
        return rows.stream().map(row -> new VersusResponse.ModerationChat(row.getCode(),
                authors.get(row.getInvitationId()), row.getBody(), row.getCreatedAt())).toList();
    }

    private Map<Long, String> chatAuthors(List<VersusChat> rows) {
        return repository.authors(rows.stream().map(VersusChat::getInvitationId).distinct().toList())
                .stream().collect(Collectors.toMap(VersusRepository.Author::id, VersusRepository.Author::name));
    }

    private List<VersusResponse.Chat> chats(List<VersusChat> rows, Function<VersusChat, Side> side) {
        var authors = chatAuthors(rows);
        return rows.stream().map(row -> new VersusResponse.Chat(row.getCode(), authors.get(row.getInvitationId()),
                side.apply(row), row.getBody(), row.getCreatedAt())).toList();
    }

    private VersusResponse.Match view(VersusMatch match, VersusMatchOption.Sides sides) {
        if (match == null || match.getPhase() == Phase.VOID) {
            return null;
        }
        return matchView(match, sides, repository::label, repository.roundProgress(match));
    }

    private List<VersusResponse.Match> views(VersusGame game, List<VersusMatch> matches,
                                             Map<Long, List<VersusMatchOption>> assignments) {
        var labels = labels(repository.options(game.getContentId()));
        Map<Integer, Integer> counts = new HashMap<>();
        Map<Integer, Integer> position = new HashMap<>();
        for (var match : matches) {
            if (match.getPhase() != Phase.BYE) {
                counts.merge(match.getRoundNo(), 1, Integer::sum);
            }
        }
        return matches.stream().map(match -> {
            int round = match.getRoundNo();
            int ballotNumber = match.getPhase() == Phase.BYE ? 0 : position.merge(round, 1, Integer::sum);
            var progress = new VersusRepository.RoundProgress(counts.getOrDefault(round, 0), ballotNumber);
            return matchView(match, sides(assignments, match), labels::get, progress);
        }).toList();
    }

    private VersusResponse.Match matchView(VersusMatch match, VersusMatchOption.Sides sides,
                                           Function<Long, String> label, VersusRepository.RoundProgress progress) {
        int round = match.getRoundNo();
        // Balance uses round 1 for every question. World Cup rounds include slots awarded a bye.
        int slotCount = round == 1 ? progress.ballots() : round / 2;
        Integer ballotNumber = match.getPhase() == Phase.BYE ? null : progress.ballotNumber();
        return new VersusResponse.Match(match.getCode(), round, match.getSlotNo() + 1,
                slotCount, ballotNumber, progress.ballots(), match.getPhase(), match.getQuestion(),
                label.apply(sides.optionId(Side.A)), label.apply(sides.optionId(Side.B)));
    }

    private static Map<Long, String> labels(List<VersusOption> options) {
        return options.stream().collect(Collectors.toMap(VersusOption::getId, VersusOption::getLabel));
    }

    private static VersusMatchOption.Sides sides(Map<Long, List<VersusMatchOption>> assignments, VersusMatch match) {
        return VersusMatchOption.Sides.from(match == null ? List.of() : assignments.getOrDefault(match.getId(), List.of()));
    }

    private VersusResponse.Tally tally(VersusMatch match, VersusMatchOption.Sides sides) {
        if (match == null || match.getPhase() != Phase.CLOSED) {
            return null;
        }
        return tally(sides.a().getVoteCount(), sides.b().getVoteCount());
    }

    private VersusResponse.Tally tally(long a, long b) {
        double total = (double) a + b;
        return new VersusResponse.Tally(a, b, total == 0 ? null : a / total, total == 0 ? null : b / total, total == 0);
    }

    private UUID code(VersusMatch match) {
        return match == null ? null : match.getCode();
    }

    private void requireResults(VersusGame game) {
        if (game.getStatus() != Status.COMPLETED) {
            throw new DrawEventException(ErrorCode.VERSUS_CONFLICT);
        }
        requireRetained(game);
    }

    private void requireRetained(VersusGame game) {
        if (game.getStatus() == Status.COMPLETED && Versus.resultsExpired(game.getCompletedAt(), now())) {
            throw new DrawEventException(ErrorCode.VERSUS_RESULTS_EXPIRED);
        }
    }

    private OffsetDateTime now() {
        return OffsetDateTime.now(clock);
    }
}
