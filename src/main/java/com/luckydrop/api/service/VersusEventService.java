package com.luckydrop.api.service;

import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.domain.versus.dto.VersusResponse;
import com.luckydrop.api.service.VersusQueryService.Screen;
import com.luckydrop.api.service.VersusQueryService.Viewer;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class VersusEventService {
    private final VersusCommandService commands;
    private final VersusQueryService queries;
    private final VersusLifecycleService lifecycle;
    private final VersusPresence presence;
    private final TaskExecutor executor;
    private final Clock clock;
    private final Map<UUID, Subscription> connections = new ConcurrentHashMap<>();

    public VersusEventService(VersusCommandService commands, VersusQueryService queries,
                              VersusLifecycleService lifecycle, VersusPresence presence,
                              @Qualifier("versusEventExecutor") TaskExecutor executor, Clock clock) {
        this.commands = commands;
        this.queries = queries;
        this.lifecycle = lifecycle;
        this.presence = presence;
        this.executor = executor;
        this.clock = clock;
    }

    public SseEmitter manager(String code, Screen screen, Authentication authentication) {
        lifecycle.reconcile(code);
        Instant expires = authentication instanceof JwtAuthenticationToken jwt ? jwt.getToken().getExpiresAt() : null;
        return subscribe(queries.managerViewer(code, screen), expires, null);
    }

    public SseEmitter participant(String code, String invitationCode) {
        lifecycle.reconcile(code);
        UUID connectionId = UUID.randomUUID();
        try {
            var admitted = commands.reserveAdmission(code, invitationCode, connectionId);
            return subscribe(new Viewer(code, admitted.contentId(), Screen.PARTICIPANT, admitted.invitationId(), connectionId),
                    null, invitationCode);
        } catch (RuntimeException failure) {
            presence.disconnect(connectionId);
            throw failure;
        }
    }

    private SseEmitter subscribe(Viewer viewer, Instant expires, String invitationCode) {
        var sub = new Subscription(viewer, expires);
        connections.put(sub.id, sub);
        sub.emitter.onCompletion(() -> remove(sub));
        sub.emitter.onTimeout(() -> close(sub));
        sub.emitter.onError(error -> remove(sub));
        try {
            requireToken(sub);
            boolean participant = viewer.screen() == Screen.PARTICIPANT;
            var snapshot = participant ? queries.initialParticipantSnapshot(viewer) : queries.snapshot(viewer, -1, true);
            if (snapshot.complete()) {
                throw new DrawEventException(ErrorCode.VERSUS_CONFLICT);
            }
            if (!participant && queries.snapshot(viewer, snapshot.revision(), false).complete()) {
                throw new DrawEventException(ErrorCode.VERSUS_CONFLICT);
            }
            requireToken(sub);
            sendState(sub, "snapshot", snapshot.state());
            if (participant) {
                // MVC buffers sends until it installs the response handler after this method returns.
                commands.confirmAdmission(viewer.contentCode(), invitationCode, sub.id);
            }
            sub.initialized = true;
            if (sub.pending.get()) {
                enqueue(sub);
            }
            return sub.emitter;
        } catch (IOException failure) {
            close(sub);
            throw new DrawEventException(ErrorCode.RETRYABLE_ERROR);
        } catch (RuntimeException failure) {
            close(sub);
            throw failure;
        }
    }

    @TransactionalEventListener
    public void changed(VersusChanged event) {
        connections.values().stream().filter(sub -> sub.viewer.contentId() == event.contentId())
                .filter(sub -> event.hostVisible() || sub.viewer.screen() != Screen.HOST)
                .forEach(this::requestRefresh);
    }

    @Scheduled(fixedDelay = 5000)
    public void heartbeat() {
        connections.values().forEach(sub -> {
            sub.heartbeat.set(true);
            requestRefresh(sub);
        });
    }

    private void requestRefresh(Subscription sub) {
        sub.pending.set(true);
        if (sub.initialized) {
            enqueue(sub);
        }
    }

    private void enqueue(Subscription sub) {
        if (!connections.containsKey(sub.id) || !sub.running.compareAndSet(false, true)) {
            return;
        }
        try {
            executor.execute(() -> drain(sub));
        } catch (TaskRejectedException busy) {
            sub.running.set(false);
            // Keep the pending refresh for the next heartbeat.
        }
    }

    private void drain(Subscription sub) {
        try {
            if (!sub.pending.getAndSet(false) || !connections.containsKey(sub.id)) {
                return;
            }
            boolean heartbeat = sub.heartbeat.getAndSet(false);
            requireToken(sub);
            if (heartbeat) {
                lifecycle.reconcile(sub.viewer.contentCode());
            }
            var snapshot = queries.snapshot(sub.viewer, sub.seenRevision, true);
            sub.seenRevision = snapshot.revision();
            if (!connections.containsKey(sub.id)) {
                return;
            }
            if (snapshot.state() != null && !sameScreen(sub.lastState, snapshot.state())) {
                requireToken(sub);
                // Recheck in a fresh snapshot so a racing access revocation cannot use the earlier authorization.
                var latest = queries.snapshot(sub.viewer, snapshot.revision(), false);
                if (latest.revision() != snapshot.revision()) {
                    sub.seenRevision = sub.lastState.revision();
                    sub.pending.set(true);
                    return;
                }
                sendState(sub, "state", snapshot.state());
            } else if (heartbeat) {
                sub.emitter.send(SseEmitter.event().comment("heartbeat"));
            }
            if (snapshot.complete()) {
                close(sub);
            }
        } catch (DrawEventException | IOException | IllegalStateException failure) {
            close(sub);
        } finally {
            sub.running.set(false);
            if (sub.pending.get()) {
                enqueue(sub);
            }
        }
    }

    private boolean sameScreen(VersusResponse.State old, VersusResponse.State next) {
        if (next instanceof VersusResponse.ParticipantState player && player.chatWindow() != null
                && player.chatWindow().totalCount() > 0 && old.revision() != next.revision()) {
            // A change to older chat history can leave the entire latest window identical.
            return false;
        }
        // A database revision can include a write that this screen is not allowed to observe.
        return Objects.equals(withoutRevision(old), withoutRevision(next));
    }

    private VersusResponse.State withoutRevision(VersusResponse.State state) {
        return switch (state) {
            case VersusResponse.HostState host -> new VersusResponse.HostState(host.mode(), host.status(),
                    host.lobbyOpen(), host.chatEnabled(), 0, host.controlVersion(), host.currentMatchCode(),
                    host.schedule(), host.moderationChats(), host.finalTally(), host.lastActionAt(), host.pausedAt(), host.completedAt());
            case VersusResponse.MainState main -> new VersusResponse.MainState(main.mode(), main.status(),
                    main.lobbyOpen(), main.chatEnabled(), 0, main.currentMatchCode(), main.match(), main.aLive(),
                    main.bLive(), main.aRecentChats(), main.bRecentChats(), main.finalTally());
            case VersusResponse.ParticipantState player -> new VersusResponse.ParticipantState(player.mode(),
                    player.status(), player.lobbyOpen(), player.chatEnabled(), 0, player.currentMatchCode(),
                    player.match(), player.liveTally(), player.aLive(), player.bLive(), player.finalTally(),
                    player.chatWindow(), player.nickname(), player.side(), player.voteVersion(), player.lastRequestId());
            default -> state;
        };
    }

    private void sendState(Subscription sub, String event, VersusResponse.State state) throws IOException {
        sub.emitter.send(SseEmitter.event().name(event).id(Long.toString(state.revision())).data(state));
        sub.seenRevision = state.revision();
        sub.lastState = state;
    }

    private void requireToken(Subscription sub) {
        if (sub.expires != null && !clock.instant().isBefore(sub.expires)) {
            throw new DrawEventException(ErrorCode.TOKEN_EXPIRED);
        }
    }

    private void remove(Subscription sub) {
        connections.remove(sub.id, sub);
        presence.disconnect(sub.id);
    }

    private void close(Subscription sub) {
        remove(sub);
        sub.emitter.complete();
    }

    private static final class Subscription {
        private final UUID id;
        private final Viewer viewer;
        private final Instant expires;
        private final SseEmitter emitter = new SseEmitter(0L);
        private final AtomicBoolean running = new AtomicBoolean();
        private final AtomicBoolean pending = new AtomicBoolean();
        private final AtomicBoolean heartbeat = new AtomicBoolean();
        private volatile boolean initialized;
        private long seenRevision = -1;
        private VersusResponse.State lastState;

        private Subscription(Viewer viewer, Instant expires) {
            this.id = viewer.connectionId();
            this.viewer = viewer;
            this.expires = expires;
        }
    }
}
