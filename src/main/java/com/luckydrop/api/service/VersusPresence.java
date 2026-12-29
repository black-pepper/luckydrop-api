package com.luckydrop.api.service;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;

@Component
public class VersusPresence {
    private record Participant(long contentId, long invitationId, boolean connected) {
    }

    private final Map<UUID, Participant> connections = new ConcurrentHashMap<>();

    private final ReentrantLock[] commitLocks = new ReentrantLock[64];

    public VersusPresence() {
        for (int i = 0; i < commitLocks.length; i++) {
            commitLocks[i] = new ReentrantLock();
        }
    }

    // Commands take the database game lock first. This lock bridges its release at commit
    // and the in-memory update, so the next command cannot observe just half of a change.
    void reserve(UUID connectionId, long contentId, long invitationId) {
        var lock = commitLock(contentId);
        lock.lock();
        try {
            connections.put(connectionId, new Participant(contentId, invitationId, false));
        } finally {
            lock.unlock();
        }
    }

    boolean registered(UUID connectionId) {
        return connections.containsKey(connectionId);
    }

    boolean activateOnCommit(UUID connectionId, long contentId, long invitationId) {
        var lock = commitLock(contentId);
        lock.lock();
        var pending = new Participant(contentId, invitationId, false);
        if (!pending.equals(connections.get(connectionId))) {
            lock.unlock();
            return false;
        }
        afterCompletion(lock, () -> connections.replace(connectionId, pending,
                new Participant(contentId, invitationId, true)));
        return true;
    }

    void cancelOnCommit(long contentId) {
        var lock = commitLock(contentId);
        lock.lock();
        afterCompletion(lock, () -> connections.values().removeIf(entry -> entry.contentId == contentId));
    }

    private void afterCompletion(ReentrantLock lock, Runnable onCommit) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public int getOrder() {
                return HIGHEST_PRECEDENCE;
            }

            @Override
            public void afterCompletion(int status) {
                try {
                    if (status == STATUS_COMMITTED) {
                        onCommit.run();
                    }
                } finally {
                    lock.unlock();
                }
            }
        });
    }

    private ReentrantLock commitLock(long contentId) {
        return commitLocks[Math.floorMod(contentId, commitLocks.length)];
    }

    void disconnect(UUID connectionId) {
        connections.remove(connectionId);
    }

    Set<Long> participants(long contentId) {
        var lock = commitLock(contentId);
        lock.lock();
        try {
            return connections.values().stream()
                    .filter(participant -> participant.contentId == contentId && participant.connected)
                    .map(Participant::invitationId).collect(Collectors.toSet());
        } finally {
            lock.unlock();
        }
    }
}
