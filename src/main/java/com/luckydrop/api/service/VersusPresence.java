package com.luckydrop.api.service;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Component
public class VersusPresence {
    private record Participant(long contentId, long invitationId, boolean connected) {
    }

    private final Map<UUID, Participant> connections = new ConcurrentHashMap<>();

    // Called under the game row lock. A missing durable admission means the prior entry ended.
    void reserve(UUID connectionId, long contentId, long invitationId, boolean alreadyAdmitted) {
        if (!alreadyAdmitted) {
            connections.forEach((id, entry) -> {
                if (entry.contentId == contentId && entry.invitationId == invitationId) {
                    connections.remove(id);
                }
            });
        }
        connections.put(connectionId, new Participant(contentId, invitationId, false));
    }

    boolean registered(UUID connectionId) {
        return connections.containsKey(connectionId);
    }

    boolean connect(UUID connectionId) {
        return connections.computeIfPresent(connectionId, (id, entry) ->
                new Participant(entry.contentId, entry.invitationId, true)) != null;
    }

    void disconnect(UUID connectionId) {
        connections.remove(connectionId);
    }

    Set<Long> participants(long contentId) {
        return connections.values().stream().filter(participant -> participant.contentId == contentId && participant.connected)
                .map(Participant::invitationId).collect(Collectors.toSet());
    }
}
