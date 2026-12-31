package com.luckydrop.api.service;

public record VersusChanged(long contentId, boolean hostVisible) {
    public VersusChanged(long contentId) {
        this(contentId, true);
    }
}
