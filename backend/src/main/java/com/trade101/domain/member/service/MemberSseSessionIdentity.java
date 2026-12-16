package com.trade101.domain.member.service;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.global.sse.RealtimeMemberLogout;
import com.trade101.global.sse.SseConnectionRegistry;
import com.trade101.global.sse.SseMemberIdentity;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

@Component
public class MemberSseSessionIdentity implements SseMemberIdentity {
    private final MemberSessionService sessions;
    private final SseConnectionRegistry registry;
    private final ApplicationEventPublisher events;

    public MemberSseSessionIdentity(MemberSessionService sessions, SseConnectionRegistry registry,
            ApplicationEventPublisher events) {
        this.sessions = sessions;
        this.registry = registry;
        this.events = events;
    }

    @Override
    public OptionalLong authenticatedMember(HttpServletRequest request) {
        return authenticatedOwner(request).map(owner -> OptionalLong.of(owner.memberId())).orElse(OptionalLong.empty());
    }

    @Override
    public Optional<Owner> authenticatedOwner(HttpServletRequest request) {
        return principal(request).filter(sessions::isCurrent).map(identity -> new Owner(identity.memberId(), identity.sessionId()));
    }

    @Override
    public BooleanSupplier streamAuthorization(HttpServletRequest request) {
        return new StreamGuard(sessions, principal(request).orElse(null));
    }

    public record ConnectionFrame(MemberSessionService sessions, Identity identity, long version,
            BooleanSupplier valid, LongConsumer measured) implements BooleanSupplier {
        @Override
        public boolean getAsBoolean() {
            long started = System.nanoTime();
            boolean connected = sessions.isCurrentConnection(identity, version);
            measured.accept(started);
            return connected && valid.getAsBoolean();
        }
    }

    private record StreamGuard(MemberSessionService sessions, Identity identity) implements StreamAuthorization {
        @Override
        public boolean getAsBoolean() {
            return identity != null && sessions.isCurrent(identity);
        }

        @Override
        public Decision beforeWrite(BooleanSupplier current) {
            if (!(current instanceof ConnectionFrame frame)) {
                return StreamAuthorization.super.beforeWrite(current);
            }
            // 같은 세션의 연결 조회만 인증 버전과 만료까지 한 번에 보증한다.
            if (identity != null && sessions == frame.sessions() && identity.equals(frame.identity())
                    && frame.getAsBoolean()) {
                return Decision.WRITE;
            }
            // 연결 교체나 오래된 선택은 해당 프레임만 버린다. 세션 만료는 전체 스트림을 닫는다.
            return getAsBoolean() ? Decision.DISCARD : Decision.CLOSE;
        }
    }

    private Optional<Identity> principal(HttpServletRequest request) {
        if (request.getUserPrincipal() instanceof Authentication auth && auth.isAuthenticated()
                && auth.getPrincipal() instanceof Identity identity) {
            return Optional.of(identity);
        }
        return Optional.empty();
    }

    @EventListener
    void sessionEnded(MemberSessionService.SessionEnded event) {
        var identity = event.identity();
        events.publishEvent(new RealtimeMemberLogout(new Owner(identity.memberId(), identity.sessionId())));
    }

    @EventListener
    void credentialsChanged(MemberKiwoomConnectionService.ConnectionChanged event) {
        closeCurrent(event.memberId());
    }

    @EventListener
    void passwordReset(PasswordResetService.PasswordReset event) {
        closeCurrent(event.memberId());
    }

    private void closeCurrent(long memberId) {
        var stream = registry.currentMemberStream(memberId);
        if (stream != null) {
            events.publishEvent(new RealtimeMemberLogout(stream.owner()));
        }
    }
}
