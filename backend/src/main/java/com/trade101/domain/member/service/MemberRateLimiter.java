package com.trade101.domain.member.service;

import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class MemberRateLimiter {
    private static final int MAX_BUCKETS = 50_000;
    private final Map<String, ArrayDeque<Attempt>> entries = new HashMap<>();
    private final Clock clock;
    private final int resendSeconds;
    private final int emailLimit;
    private final int mailIpLimit;
    private final int loginEmailLimit;
    private final int loginIpLimit;
    private final int reauthLimit;
    private Instant nextCleanup = Instant.MIN;

    public MemberRateLimiter(Clock clock,
            @Value("${TRADE101_MAIL_RESEND_SECONDS:60}") int resendSeconds,
            @Value("${TRADE101_MAIL_EMAIL_LIMIT:5}") int emailLimit,
            @Value("${TRADE101_MAIL_IP_LIMIT:30}") int mailIpLimit,
            @Value("${TRADE101_LOGIN_EMAIL_LIMIT:5}") int loginEmailLimit,
            @Value("${TRADE101_LOGIN_IP_LIMIT:30}") int loginIpLimit,
            @Value("${TRADE101_REAUTH_LIMIT:5}") int reauthLimit) {
        if (resendSeconds < 1 || resendSeconds > 3600
                || java.util.stream.IntStream.of(emailLimit, mailIpLimit, loginEmailLimit, loginIpLimit, reauthLimit)
                        .anyMatch(limit -> limit < 1)) {
            throw new IllegalArgumentException("Member request limits must be positive");
        }
        this.clock = clock;
        this.resendSeconds = resendSeconds;
        this.emailLimit = emailLimit;
        this.mailIpLimit = mailIpLimit;
        this.loginEmailLimit = loginEmailLimit;
        this.loginIpLimit = loginIpLimit;
        this.reauthLimit = reauthLimit;
    }

    public void mail(String purpose, String lookup, String ip) {
        reserve(List.of(new Limit("delay:" + purpose + ":" + lookup, 1, Duration.ofSeconds(resendSeconds)),
                new Limit("mail:" + purpose + ":" + lookup, emailLimit, Duration.ofHours(1)),
                new Limit("mail-ip:" + ip, mailIpLimit, Duration.ofHours(1))));
    }

    public Runnable login(String lookup, String ip) {
        return reserve(List.of(new Limit("login:" + lookup, loginEmailLimit, Duration.ofMinutes(15)),
                new Limit("login-ip:" + ip, loginIpLimit, Duration.ofMinutes(15))));
    }

    public Runnable reauth(long memberId) {
        return reserve(List.of(new Limit("reauth:" + memberId, reauthLimit, Duration.ofMinutes(15))));
    }

    private synchronized Runnable reserve(List<Limit> limits) {
        Instant now = clock.instant();
        if (!now.isBefore(nextCleanup)) {
            entries.values().forEach(bucket -> prune(bucket, now.minus(Duration.ofHours(1))));
            entries.values().removeIf(ArrayDeque::isEmpty);
            nextCleanup = now.plusSeconds(60);
        }
        int newBuckets = 0;
        for (Limit limit : limits) {
            var bucket = entries.get(limit.key());
            if (bucket == null) {
                newBuckets++;
            } else {
                prune(bucket, now.minus(limit.window()));
                if (bucket.size() >= limit.max()) {
                    throw new BusinessException(ErrorCode.AUTH_RATE_LIMIT);
                }
            }
        }
        if (entries.size() + newBuckets > MAX_BUCKETS) {
            throw new BusinessException(ErrorCode.AUTH_RATE_LIMIT);
        }
        Attempt marker = new Attempt(now);
        limits.forEach(limit -> entries.computeIfAbsent(limit.key(), key -> new ArrayDeque<>()).add(marker));
        return () -> release(limits, marker);
    }

    private synchronized void release(List<Limit> limits, Attempt marker) {
        for (Limit limit : limits) {
            var bucket = entries.get(limit.key());
            if (bucket != null) {
                bucket.removeIf(entry -> entry == marker);
                if (bucket.isEmpty()) {
                    entries.remove(limit.key());
                }
            }
        }
    }

    private void prune(ArrayDeque<Attempt> bucket, Instant start) {
        while (!bucket.isEmpty() && !bucket.peekFirst().at().isAfter(start)) {
            bucket.removeFirst();
        }
    }

    private record Attempt(Instant at) {
    }

    private record Limit(String key, int max, Duration window) {
    }
}
