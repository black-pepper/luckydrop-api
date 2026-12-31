package com.luckydrop.api.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.versus.chat")
public record VersusChatProperties(int pageSize, int maxPageSize, int snapshotSize) {
    public VersusChatProperties {
        if (pageSize < 1 || pageSize > maxPageSize || snapshotSize < 1 || snapshotSize > maxPageSize) {
            throw new IllegalArgumentException("Invalid VS chat page or snapshot size");
        }
    }
}
