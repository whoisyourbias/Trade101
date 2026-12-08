package com.trade101.domain.member.service;

import com.trade101.domain.member.entity.Member;
import com.trade101.domain.member.entity.MemberAuthLink;
import com.trade101.domain.member.entity.MemberAuthLink.Purpose;
import com.trade101.domain.member.repository.MemberAuthLinkRepository;
import com.trade101.domain.member.repository.MemberRepository;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class MemberAuthLinkService {
    private final MemberAuthLinkRepository links;
    private final MemberRepository members;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;
    private final MemberLifecycle lifecycle;
    private final Clock clock;
    private final String publicUrl;
    private final SecureRandom random = new SecureRandom();

    public MemberAuthLinkService(MemberAuthLinkRepository links, MemberRepository members,
            ApplicationEventPublisher events, TransactionTemplate tx, MemberLifecycle lifecycle, Clock clock,
            @Value("${trade101.member.public-url}") String publicUrl) {
        this.links = links;
        this.members = members;
        this.events = events;
        this.tx = tx;
        this.lifecycle = lifecycle;
        this.clock = clock;
        this.publicUrl = publicUrl;
    }

    public void issue(Member member, Purpose purpose) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        var now = clock.instant();
        boolean signup = purpose == Purpose.SIGNUP;
        links.supersede(member.getId(), purpose, now);
        links.save(new MemberAuthLink(member.getId(), purpose, digest(bytes), now,
                now.plus(signup ? Duration.ofHours(24) : Duration.ofMinutes(30))));
        events.publishEvent(new AuthMailDelivery.Requested(member.getEmailDelivery(),
                signup ? "Trade101 가입 이메일 확인" : "Trade101 비밀번호 재설정",
                link(signup ? "/auth/verify-email" : "/auth/reset-password/confirm", encoded)));
    }

    public long consume(String token, Purpose purpose, Consumer<Member> change) {
        byte[] digest = digest(decode(token));
        long memberId = links.findOwner(digest).orElseThrow(this::invalidLink);
        lifecycle.ordered(memberId, () -> tx.execute(status -> {
            Member member = members.lockById(memberId).orElseThrow(this::invalidLink);
            MemberAuthLink link = links.lockByDigest(digest).orElseThrow(this::invalidLink);
            var now = clock.instant();
            if (!link.usable(purpose, now)) {
                throw invalidLink();
            }
            change.accept(member);
            link.consume(now);
            return null;
        }));
        return memberId;
    }

    private String link(String path, String token) {
        URI origin = URI.create(publicUrl);
        boolean local = "http".equals(origin.getScheme()) && "localhost".equals(origin.getHost());
        if (origin.getHost() == null || origin.getUserInfo() != null || (!local && !"https".equals(origin.getScheme()))) {
            throw new IllegalStateException("Trade101 member public URL must use HTTPS");
        }
        return origin.resolve(path).toString() + "#token=" + token;
    }

    private byte[] decode(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_-]{43}")) {
            throw invalidLink();
        }
        byte[] decoded = Base64.getUrlDecoder().decode(value);
        if (!Base64.getUrlEncoder().withoutPadding().encodeToString(decoded).equals(value)) {
            throw invalidLink();
        }
        return decoded;
    }

    private byte[] digest(byte[] value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }

    private BusinessException invalidLink() {
        return new BusinessException(ErrorCode.AUTH_LINK_INVALID);
    }
}
