package com.luckydrop.api.service;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Component
public class VersusPresence {
    private record Participant(long contentId, long invitationId) {
    }

    private final Map<UUID, Participant> connections = new ConcurrentHashMap<>();

    void connect(UUID connectionId, long contentId, long invitationId) {
        connections.put(connectionId, new Participant(contentId, invitationId));
    }

    void disconnect(UUID connectionId) {
        connections.remove(connectionId);
    }

    Set<Long> participants(long contentId) {
        return connections.values().stream().filter(participant -> participant.contentId == contentId)
                .map(Participant::invitationId).collect(Collectors.toSet());
    }
}
