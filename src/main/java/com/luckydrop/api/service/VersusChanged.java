package com.luckydrop.api.service;

/** A null invitation ID indicates a change visible to every screen. */
public record VersusChanged(long contentId, Long invitationId) {
    public VersusChanged(long contentId) {
        this(contentId, null);
    }
}
