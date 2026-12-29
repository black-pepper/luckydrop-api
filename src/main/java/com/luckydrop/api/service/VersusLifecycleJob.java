package com.luckydrop.api.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.OffsetDateTime;

@Component
@RequiredArgsConstructor
@Slf4j
public class VersusLifecycleJob {
    private final VersusLifecycleService lifecycle;
    private final Clock clock;

    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(fixedDelay = 60000, initialDelay = 60000)
    public void reconcile() {
        for (long contentId : lifecycle.due(OffsetDateTime.now(clock))) {
            try {
                lifecycle.reconcile(contentId);
            } catch (RuntimeException failure) {
                log.warn("VS deadline processing failed: contentId={}, exceptionType={}",
                        contentId, failure.getClass().getSimpleName());
            }
        }
    }
}
