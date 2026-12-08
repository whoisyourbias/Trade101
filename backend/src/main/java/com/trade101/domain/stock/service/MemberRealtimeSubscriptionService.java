package com.trade101.domain.stock.service;

import com.trade101.domain.member.repository.MemberRepository;
import com.trade101.domain.member.service.MemberKiwoomConnectionService.ConnectionChanged;
import com.trade101.domain.member.service.MemberLifecycle;
import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.member.service.MemberSessionService.SessionEnded;
import com.trade101.domain.member.service.PasswordResetService.PasswordReset;
import com.trade101.domain.stock.gateway.MemberRealtimeGateway;
import com.trade101.domain.stock.gateway.MemberRealtimeGateway.Subscription;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.event.EventAudience;
import com.trade101.global.event.RealtimeEvent;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class MemberRealtimeSubscriptionService {
    private record Ticket(UUID id, Identity identity, long version, AtomicReference<Subscription> upstream) {
    }

    private final ConcurrentHashMap<UUID, Ticket> subscriptions = new ConcurrentHashMap<>();
    private final MemberSessionService sessions;
    private final MemberLifecycle lifecycle;
    private final MemberRepository members;
    private final MemberRealtimeGateway gateway;

    public MemberRealtimeSubscriptionService(MemberSessionService sessions, MemberLifecycle lifecycle,
            MemberRepository members, MemberRealtimeGateway gateway) {
        this.sessions = sessions;
        this.lifecycle = lifecycle;
        this.members = members;
        this.gateway = gateway;
    }

    /** downstream은 유효성 확인 직후 마지막 전송 계층에 논블로킹 방식으로 이벤트를 넘긴다. */
    public Subscription subscribe(Identity identity, List<String> symbols,
            Consumer<RealtimeEvent> downstream, Consumer<Throwable> ended) {
        if (identity == null) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
        Ticket ticket = lifecycle.ordered(identity.memberId(), () -> {
            sessions.requireCurrent(identity);
            long version = members.connectionVersion(identity.memberId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.KIWOOM_CONNECTION_REQUIRED));
            Ticket created = new Ticket(UUID.randomUUID(), identity, version, new AtomicReference<>());
            subscriptions.put(created.id(), created);
            return created;
        });

        try {
            var upstream = gateway.open(identity.memberId(), ticket.version(), List.copyOf(symbols), () -> current(ticket),
                    event -> deliver(ticket, event, downstream), failure -> {
                        if (close(ticket)) {
                            ended.accept(failure);
                        }
                    });
            ticket.upstream().set(upstream);
            if (!current(ticket)) {
                close(ticket);
            }
            return () -> close(ticket);
        } catch (RuntimeException failure) {
            close(ticket);
            throw failure;
        }
    }

    private void deliver(Ticket ticket, RealtimeEvent event, Consumer<RealtimeEvent> downstream) {
        if (!EventAudience.member(ticket.identity().memberId()).equals(event.audience())
                || event.type() != RealtimeEvent.Type.STOCK_TRADE) {
            return;
        }
        boolean sent = lifecycle.ordered(ticket.identity().memberId(), () -> {
            if (!current(ticket)) {
                return false;
            }
            downstream.accept(event);
            return true;
        });
        if (!sent) {
            close(ticket);
        }
    }

    private boolean current(Ticket ticket) {
        return subscriptions.containsKey(ticket.id()) && sessions.isCurrent(ticket.identity())
                && members.connectionVersion(ticket.identity().memberId()).orElse(-1L) == ticket.version()
                && sessions.isCurrent(ticket.identity());
    }

    @EventListener
    void sessionEnded(SessionEnded event) {
        closeMatching(ticket -> ticket.identity().sessionId().equals(event.identity().sessionId()));
    }

    @EventListener
    void passwordReset(PasswordReset event) {
        closeMatching(ticket -> ticket.identity().memberId() == event.memberId()
                && !sessions.isCurrent(ticket.identity()));
    }

    @EventListener
    void connectionChanged(ConnectionChanged event) {
        closeMatching(ticket -> ticket.identity().memberId() == event.memberId()
                && ticket.version() == event.previousVersion());
    }

    @Scheduled(fixedDelay = 10_000)
    void clearExpiredSubscriptions() {
        closeMatching(ticket -> !current(ticket));
    }

    private void closeMatching(Predicate<Ticket> predicate) {
        subscriptions.values().stream().filter(predicate).forEach(this::close);
    }

    private boolean close(Ticket ticket) {
        boolean removed = lifecycle.ordered(ticket.identity().memberId(), () -> subscriptions.remove(ticket.id(), ticket));
        Subscription upstream = ticket.upstream().getAndSet(null);
        if (upstream != null) {
            upstream.close();
        }
        return removed;
    }
}
