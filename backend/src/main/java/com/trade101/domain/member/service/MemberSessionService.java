package com.trade101.domain.member.service;

import com.trade101.domain.member.repository.MemberRepository;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionBindingEvent;
import jakarta.servlet.http.HttpSessionBindingListener;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

@Service
public class MemberSessionService {
    private static final String BINDING = MemberSessionService.class.getName();

    public record Identity(long memberId, long authVersion, String sessionId) {
        @Override
        public String toString() {
            return "MemberSession[REDACTED]";
        }
    }

    public record SessionEnded(Identity identity) {
    }

    private final ApplicationEventPublisher events;
    private final MemberRepository members;
    private final MemberLifecycle lifecycle;
    private final Clock clock;
    private final Duration idle;
    private final Map<String, Instant> deadlines = new ConcurrentHashMap<>();

    public MemberSessionService(MemberRepository members, MemberLifecycle lifecycle, Clock clock,
            ApplicationEventPublisher events,
            @Value("${server.servlet.session.timeout}") Duration idle) {
        this.events = events;
        this.members = members;
        this.lifecycle = lifecycle;
        this.clock = clock;
        this.idle = idle;
    }

    public Identity open(HttpServletRequest request, long memberId, long authVersion) {
        HttpSession session = request.getSession();
        session.removeAttribute(BINDING);
        String id = request.changeSessionId();
        Identity identity = new Identity(memberId, authVersion, id);
        deadlines.put(id, clock.instant().plus(idle));
        session.setAttribute(BINDING, new HttpSessionBindingListener() {
            @Override
            public void valueUnbound(HttpSessionBindingEvent event) {
                revoke(identity);
            }
        });
        return identity;
    }

    public boolean touch(Identity identity) {
        return lifecycle.ordered(identity.memberId(), () -> {
            if (!isCurrent(identity)) {
                return false;
            }
            return deadlines.computeIfPresent(identity.sessionId(), (id, deadline) -> clock.instant().plus(idle)) != null;
        });
    }

    public boolean isCurrent(Identity identity) {
        return hasTime(identity)
                && members.authVersion(identity.memberId()).orElse(-1L) == identity.authVersion()
                && hasTime(identity);
    }

    private boolean hasTime(Identity identity) {
        Instant deadline = deadlines.get(identity.sessionId());
        return deadline != null && clock.instant().isBefore(deadline);
    }

    public void requireCurrent(Identity identity) {
        if (identity == null || !isCurrent(identity)) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
    }

    public void revoke(Identity identity) {
        Instant removed = lifecycle.ordered(identity.memberId(), () -> deadlines.remove(identity.sessionId()));
        if (removed != null) {
            events.publishEvent(new SessionEnded(identity));
        }
    }
}
