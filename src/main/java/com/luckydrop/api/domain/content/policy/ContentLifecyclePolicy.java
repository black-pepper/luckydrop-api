package com.luckydrop.api.domain.content.policy;

import java.time.Duration;
import java.time.Month;
import java.time.OffsetDateTime;
import java.time.Period;

public final class ContentLifecyclePolicy {
    private ContentLifecyclePolicy() {
    }

    public static final class Versus {
        private static final Duration INACTIVITY_LIMIT = Duration.ofHours(24);
        private static final Period PAUSE_LIMIT = Period.ofDays(30);
        private static final Period RESULT_RETENTION = Period.ofYears(2);

        private Versus() {
        }

        public static OffsetDateTime autoPauseAt(OffsetDateTime lastActionAt, OffsetDateTime now) {
            return dueAt(lastActionAt.plus(INACTIVITY_LIMIT), now);
        }

        public static OffsetDateTime autoCompleteAt(OffsetDateTime pausedAt, OffsetDateTime now) {
            return dueAt(pausedAt.plus(PAUSE_LIMIT), now);
        }

        private static OffsetDateTime dueAt(OffsetDateTime deadline, OffsetDateTime now) {
            return now.isBefore(deadline) ? null : deadline;
        }

        public static OffsetDateTime resultExpiresAt(OffsetDateTime completedAt) {
            return completedAt.plus(RESULT_RETENTION);
        }

        public static boolean resultsExpired(OffsetDateTime completedAt, OffsetDateTime now) {
            return !now.isBefore(resultExpiresAt(completedAt));
        }

        public static OffsetDateTime pauseCutoff(OffsetDateTime now) {
            return now.minus(INACTIVITY_LIMIT);
        }

        public static OffsetDateTime completeCutoff(OffsetDateTime now) {
            return now.minus(PAUSE_LIMIT);
        }

        public static OffsetDateTime retentionCandidateCutoff(OffsetDateTime now) {
            OffsetDateTime cutoff = now.minus(RESULT_RETENTION);
            // Calendar addition and subtraction differ at leap day. Recheck the exact expiry under the lock.
            if (now.getMonth() == Month.FEBRUARY && (now.getDayOfMonth() == 29
                    || (now.getDayOfMonth() == 28 && cutoff.toLocalDate().isLeapYear()))) {
                return cutoff.plusDays(1);
            }
            return cutoff;
        }
    }
}
