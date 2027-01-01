package com.luckydrop.api.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.luckydrop.api.common.exception.DrawEventException;
import com.luckydrop.api.common.exception.ErrorCode;
import com.luckydrop.api.domain.content.entity.ContentType;
import com.luckydrop.api.security.SecurityProperties;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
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

    @Autowired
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

        String ip = resolveClientIp(request);
        ContentType type = contentTypes.getIfPresent(contentCode);
        // Bound unclassified reads before SQL, independently of the VS verification budget.
        var contentRule = type == null
                ? unclassifiedLookupRule(ip, contentCode)
                : detailRule(ip, contentCode, type);
        consumeAll(ip, List.of(
                new RateLimitRule(RateLimitType.IP, ip, null, null, properties.getIpPerMinute()), contentRule));
        return type == null;
    }

    public void finishContentDetail(HttpServletRequest request, String contentCode, ContentType type) {
        rememberContentType(contentCode, type);
        String ip = resolveClientIp(request);
        // The pre-query check already charged the shared IP bucket.
        consumeAll(ip, List.of(detailRule(ip, contentCode, type)));
    }

    public void rememberContentType(String contentCode, ContentType type) {
        if (properties.isEnabled() && type != null) {
            // Content type is immutable. The hint never replaces the live content or access query.
            contentTypes.put(contentCode, type);
        }
    }

    private RateLimitRule detailRule(String ip, String contentCode, ContentType type) {
        if (type == ContentType.VERSUS) {
            return new RateLimitRule(RateLimitType.VERSUS_DETAIL, ip, contentCode, null,
                    properties.getVersusDetailIpContentPerMinute());
        }
        return new RateLimitRule(RateLimitType.IP_CONTENT, ip, contentCode, null, properties.getIpContentPerMinute());
    }

    private RateLimitRule unclassifiedLookupRule(String ip, String contentCode) {
        return new RateLimitRule(RateLimitType.UNCLASSIFIED_LOOKUP, ip, contentCode, null,
                properties.getIpContentPerMinute());
    }

    public void checkVerificationRequest(HttpServletRequest request, String contentCode, String invitationCode) {
        checkInvitationCodeRequest(request, contentCode, invitationCode, true);
    }

    public void checkInvitationCodeRequest(HttpServletRequest request, String contentCode, String invitationCode) {
        checkInvitationCodeRequest(request, contentCode, invitationCode, false);
    }

    private void checkInvitationCodeRequest(HttpServletRequest request, String contentCode, String invitationCode,
                                            boolean verify) {
        if (!properties.isEnabled()) {
            return;
        }

        String clientIp = resolveClientIp(request);
        var rules = new ArrayList<>(List.of(
                new RateLimitRule(RateLimitType.IP, clientIp, null, null, properties.getIpPerMinute()),
                new RateLimitRule(RateLimitType.IP_CONTENT, clientIp, contentCode, null, properties.getIpContentPerMinute()),
                new RateLimitRule(
                        RateLimitType.IP_CONTENT_INVITATION,
                        clientIp,
                        contentCode,
                        invitationCode,
                        properties.getIpContentInvitationPerMinute()
                )
        ));
        if (verify && contentTypes.getIfPresent(contentCode) == null) {
            // GET and verify share the pre-query budget while a content code is unclassified.
            rules.add(unclassifiedLookupRule(clientIp, contentCode));
        }
        consumeAll(clientIp, rules);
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
            List<Bucket> activeBuckets = activeRules.stream()
                    .map(rule -> buckets.get(rule.key(), ignored -> newBucket(rule.limit())))
                    .toList();
            long nanosToWaitForRefill = activeBuckets.stream()
                    .mapToLong(this::nanosUntilAvailable)
                    .max()
                    .orElse(0L);
            if (nanosToWaitForRefill > 0) {
                throw rateLimitExceeded(nanosToWaitForRefill);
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
        VERSUS_DETAIL,
        UNCLASSIFIED_LOOKUP,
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
