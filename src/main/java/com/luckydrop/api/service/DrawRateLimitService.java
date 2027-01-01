package com.luckydrop.api.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.domain.content.entity.ContentType;
import com.luckydrop.api.security.SecurityProperties;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.EstimationProbe;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

@Service
public class DrawRateLimitService {

    private static final Duration DEFAULT_WINDOW = Duration.ofMinutes(1);
    private static final String UNKNOWN_IP = "unknown";
    private static final String X_FORWARDED_FOR = "X-Forwarded-For";

    private final SecurityProperties.DrawRateLimit properties;
    private final SecurityProperties.VersusRateLimit versusProperties;
    private final Cache<RateLimitKey, Boolean> versusConfirmed;
    private final Cache<String, ContentType> contentTypes;
    private final Cache<RateLimitKey, Bucket> buckets;
    private final Cache<String, Object> consumeLocks;

    public DrawRateLimitService(SecurityProperties securityProperties) {
        this.properties = securityProperties.getDrawRateLimit();
        this.versusProperties = securityProperties.getVersusRateLimit();
        this.versusConfirmed = Caffeine.newBuilder()
                .maximumSize(this.properties.getBucketCacheMaxSize())
                .expireAfterWrite(bucketTtl())
                .build();
        this.contentTypes = Caffeine.newBuilder()
                .maximumSize(this.properties.getBucketCacheMaxSize())
                .expireAfterAccess(bucketTtl())
                .build();
        this.buckets = Caffeine.newBuilder()
                .maximumSize(this.properties.getBucketCacheMaxSize())
                .expireAfterAccess(bucketTtl())
                .build();
        this.consumeLocks = Caffeine.newBuilder()
                .maximumSize(this.properties.getBucketCacheMaxSize())
                .expireAfterAccess(bucketTtl())
                .build();
    }

    public boolean checkContentDetail(HttpServletRequest request, String contentCode) {
        if (!properties.isEnabled()) {
            return false;
        }

        ContentType type = knownContentType(contentCode);
        if (type == null) {
            checkUnclassifiedLookup(request, contentCode);
            return true;
        }
        checkTypedContentDetail(request, contentCode, type);
        return false;
    }

    public void finishContentDetail(HttpServletRequest request, String contentCode, ContentType type) {
        rememberContentType(contentCode, type);
        checkTypedContentDetail(request, contentCode, type);
    }

    public ContentType knownContentType(String contentCode) {
        return contentTypes.getIfPresent(contentCode);
    }

    public void rememberContentType(String contentCode, ContentType type) {
        if (properties.isEnabled() && type != null) {
            // A type hint never replaces live content and invitation checks.
            contentTypes.put(contentCode, type);
        }
    }

    public void checkUnclassifiedLookup(HttpServletRequest request, String contentCode) {
        if (!properties.isEnabled()) {
            return;
        }
        String ip = resolveClientIp(request);
        consumeAll(ip, List.of(
                new RateLimitRule(RateLimitType.UNCLASSIFIED_IP, ip, null, null,
                        properties.getUnclassifiedIpPerMinute()),
                new RateLimitRule(RateLimitType.UNCLASSIFIED_CONTENT, ip, contentCode, null,
                        properties.getUnclassifiedIpContentPerMinute())));
    }

    private void checkTypedContentDetail(HttpServletRequest request, String contentCode, ContentType type) {
        String ip = resolveClientIp(request);
        if (type == ContentType.VERSUS) {
            consumeAll(ip, List.of(
                    new RateLimitRule(RateLimitType.VERSUS_DETAIL_IP, ip, null, null,
                            properties.getVersusDetailIpPerMinute()),
                    new RateLimitRule(RateLimitType.VERSUS_DETAIL_CONTENT, ip, contentCode, null,
                            properties.getVersusDetailIpContentPerMinute())));
            return;
        }
        consumeAll(ip, List.of(
                new RateLimitRule(RateLimitType.IP, ip, null, null, properties.getIpPerMinute()),
                new RateLimitRule(RateLimitType.IP_CONTENT, ip, contentCode, null, properties.getIpContentPerMinute())));
    }

    public void checkVersusVerificationRequest(HttpServletRequest request, String contentCode, String invitationCode) {
        if (!properties.isEnabled()) {
            return;
        }
        String ip = resolveClientIp(request);
        consumeAll(ip, List.of(
                new RateLimitRule(RateLimitType.VERSUS_VERIFY_IP, ip, null, null,
                        properties.getVersusVerifyIpPerMinute()),
                new RateLimitRule(RateLimitType.VERSUS_VERIFY_CONTENT, ip, contentCode, null,
                        properties.getVersusVerifyIpContentPerMinute()),
                new RateLimitRule(RateLimitType.VERSUS_VERIFY_INVITATION, ip, contentCode, invitationCode,
                        properties.getVersusVerifyIpContentInvitationPerMinute())));
    }

    public void checkInvitationCodeRequest(HttpServletRequest request, String contentCode, String invitationCode) {
        if (!properties.isEnabled()) {
            return;
        }

        String ip = resolveClientIp(request);
        consumeAll(ip, List.of(
                new RateLimitRule(RateLimitType.IP, ip, null, null, properties.getIpPerMinute()),
                new RateLimitRule(RateLimitType.IP_CONTENT, ip, contentCode, null, properties.getIpContentPerMinute()),
                new RateLimitRule(RateLimitType.IP_CONTENT_INVITATION, ip, contentCode, invitationCode,
                        properties.getIpContentInvitationPerMinute())));
    }

    public void checkExecuteRequest(HttpServletRequest request, String contentCode, String invitationCode) {
        if (!properties.isEnabled()) {
            return;
        }

        String clientIp = resolveClientIp(request);
        consumeAll(clientIp, List.of(
                new RateLimitRule(RateLimitType.IP, clientIp, null, null, properties.getIpPerMinute()),
                new RateLimitRule(RateLimitType.IP_CONTENT, clientIp, contentCode, null, properties.getIpContentPerMinute()),
                new RateLimitRule(
                        RateLimitType.IP_CONTENT_INVITATION,
                        clientIp,
                        contentCode,
                        invitationCode,
                        properties.getIpContentInvitationPerMinute()
                ),
                new RateLimitRule(
                        RateLimitType.EXECUTE_IP_CONTENT,
                        clientIp,
                        contentCode,
                        null,
                        properties.getExecuteIpContentPerMinute()
                )
        ));
    }

    public <T> T playVersus(HttpServletRequest request, String contentCode, String invitationCode,
                            Supplier<T> operation) {
        if (!versusProperties.isEnabled()) {
            return operation.get();
        }
        String ip = resolveClientIp(request);
        RateLimitRule invitation = new RateLimitRule(RateLimitType.VERSUS_INVITATION, ip, contentCode,
                invitationCode, versusProperties.getIpContentInvitationPerMinute());
        RateLimitKey key = invitation.key();
        var rules = new ArrayList<>(List.of(
                new RateLimitRule(RateLimitType.VERSUS_IP, ip, null, null, versusProperties.getIpPerMinute()),
                new RateLimitRule(RateLimitType.VERSUS_CONTENT, ip, contentCode, null, versusProperties.getIpContentPerMinute()),
                invitation));
        if (versusConfirmed.getIfPresent(key) == null) {
            rules.add(new RateLimitRule(RateLimitType.VERSUS_UNCONFIRMED_IP, ip, null, null,
                    versusProperties.getUnconfirmedIpPerMinute()));
            rules.add(new RateLimitRule(RateLimitType.VERSUS_UNCONFIRMED_CONTENT, ip, contentCode, null,
                    versusProperties.getUnconfirmedIpContentPerMinute()));
        }
        consumeAll(ip, rules);
        try {
            // The cache only selects a rate policy. Every operation still authorizes against the database.
            T result = operation.get();
            versusConfirmed.put(key, true);
            return result;
        } catch (DrawEventException failure) {
            switch (failure.getErrorCode()) {
                case CONTENT_NOT_FOUND, CONTENT_TYPE_INVALID, CODE_NOT_FOUND, CODE_INACTIVE, CODE_EXPIRED ->
                        versusConfirmed.invalidate(key);
                default -> { }
            }
            throw failure;
        }
    }

    private long nanosUntilAvailable(Bucket bucket) {
        EstimationProbe probe = bucket.estimateAbilityToConsume(1);
        return probe.canBeConsumed() ? 0L : probe.getNanosToWaitForRefill();
    }

    String resolveClientIp(HttpServletRequest request) {
        if (properties.isTrustXForwardedFor()) {
            String forwardedFor = request.getHeader(X_FORWARDED_FOR);
            if (StringUtils.hasText(forwardedFor)) {
                return forwardedFor.split(",", 2)[0].trim();
            }
        }

        String remoteAddr = request.getRemoteAddr();
        return StringUtils.hasText(remoteAddr) ? remoteAddr : UNKNOWN_IP;
    }

    private void consumeAll(String clientIp, List<RateLimitRule> rules) {
        List<RateLimitRule> activeRules = rules.stream()
                .filter(RateLimitRule::isEnabled)
                .toList();
        if (activeRules.isEmpty()) {
            return;
        }

        Object consumeLock = consumeLocks.get(clientIp, ignored -> new Object());
        synchronized (consumeLock) {
            List<RateLimitKey> keys = activeRules.stream().map(RateLimitRule::key).toList();
            List<Bucket> activeBuckets = new ArrayList<>(keys.stream().map(buckets::getIfPresent).toList());
            long nanosToWaitForRefill = activeBuckets.stream()
                    .filter(Objects::nonNull)
                    .mapToLong(this::nanosUntilAvailable)
                    .max()
                    .orElse(0L);
            if (nanosToWaitForRefill > 0) {
                throw rateLimitExceeded(nanosToWaitForRefill);
            }
            // Only admitted requests can allocate buckets for new content or invitation keys.
            for (int i = 0; i < keys.size(); i++) {
                if (activeBuckets.get(i) == null) {
                    int limit = activeRules.get(i).limit();
                    activeBuckets.set(i, buckets.get(keys.get(i), ignored -> newBucket(limit)));
                }
            }
            boolean consumed = activeBuckets.stream().allMatch(bucket -> bucket.tryConsume(1));
            if (!consumed) {
                long retryAfterNanos = activeBuckets.stream()
                        .map(bucket -> bucket.estimateAbilityToConsume(1))
                        .filter(probe -> !probe.canBeConsumed())
                        .mapToLong(EstimationProbe::getNanosToWaitForRefill)
                        .max()
                        .orElse(window().toNanos());
                throw rateLimitExceeded(retryAfterNanos);
            }
        }
    }

    private DrawEventException rateLimitExceeded(long nanosToWaitForRefill) {
        long retryAfterSeconds = Math.max(1L, TimeUnit.NANOSECONDS.toSeconds(nanosToWaitForRefill - 1) + 1);
        return new DrawEventException(ErrorCode.RATE_LIMIT_EXCEEDED, retryAfterSeconds);
    }

    private Bucket newBucket(int limit) {
        return Bucket.builder()
                .addLimit(Bandwidth.builder()
                        .capacity(limit)
                        .refillGreedy(limit, window())
                        .build())
                .build();
    }

    private Duration window() {
        Duration window = properties.getWindow();
        if (window == null || window.isZero() || window.isNegative()) {
            return DEFAULT_WINDOW;
        }
        return window;
    }

    private Duration bucketTtl() {
        return window().multipliedBy(2);
    }

    private enum RateLimitType {
        IP,
        IP_CONTENT,
        IP_CONTENT_INVITATION,
        EXECUTE_IP_CONTENT,
        VERSUS_DETAIL_IP,
        VERSUS_DETAIL_CONTENT,
        UNCLASSIFIED_IP,
        UNCLASSIFIED_CONTENT,
        VERSUS_VERIFY_IP,
        VERSUS_VERIFY_CONTENT,
        VERSUS_VERIFY_INVITATION,
        VERSUS_IP,
        VERSUS_CONTENT,
        VERSUS_INVITATION,
        VERSUS_UNCONFIRMED_IP,
        VERSUS_UNCONFIRMED_CONTENT
    }

    private record RateLimitKey(
            RateLimitType type,
            String clientIp,
            String contentCode,
            String invitationCode
    ) {
        private RateLimitKey {
            clientIp = Objects.toString(clientIp, "");
            contentCode = Objects.toString(contentCode, "");
            invitationCode = invitationCode == null ? ""
                    : UUID.nameUUIDFromBytes(invitationCode.getBytes(StandardCharsets.UTF_8)).toString();
        }
    }

    private record RateLimitRule(
            RateLimitType type,
            String clientIp,
            String contentCode,
            String invitationCode,
            int limit
    ) {
        private boolean isEnabled() {
            return limit > 0;
        }

        private RateLimitKey key() {
            return new RateLimitKey(type, clientIp, contentCode, invitationCode);
        }
    }
}
