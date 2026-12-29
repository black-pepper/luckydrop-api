package com.luckydrop.api.service;

/** A null invitation ID indicates a change visible to every screen. */
public record VersusChanged(long contentId, Long invitationId, boolean moderationChanged) {
    public VersusChanged(long contentId, Long invitationId) {
        this(contentId, invitationId, false);
    }

    public VersusChanged(long contentId) {
        this(contentId, null);
    }
}
