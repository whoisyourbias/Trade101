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
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class MemberRealtimeSubscriptionService {
    private record Ticket(UUID id, Identity identity, long version, Consumer<Throwable> ended,
                          AtomicReference<Subscription> upstream) {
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
        long memberId = identity.memberId();
        Ticket ticket = lifecycle.ordered(memberId, () -> {
            sessions.requireCurrent(identity);
            long version = members.connectionVersion(memberId)
                    .orElseThrow(() -> new BusinessException(ErrorCode.KIWOOM_CONNECTION_REQUIRED));
            Ticket created = new Ticket(UUID.randomUUID(), identity, version, ended, new AtomicReference<>());
            subscriptions.put(created.id(), created);
            return created;
        });

        try {
            var upstream = gateway.open(memberId, ticket.version(), List.copyOf(symbols),
                    () -> requireOpen(ticket),
                    transmission -> lifecycle.ordered(memberId, () -> {
                        requireOpen(ticket);
                        return transmission.get();
                    }),
                    event -> deliver(ticket, event, downstream),
                    failure -> terminate(ticket, failure));
            ticket.upstream().set(upstream);
            closeIfInvalid(ticket);
            return () -> terminate(ticket, null);
        } catch (RuntimeException failure) {
            terminate(ticket, null);
            throw failure;
        }
    }

    private void deliver(Ticket ticket, RealtimeEvent event, Consumer<RealtimeEvent> downstream) {
        if (!EventAudience.member(ticket.identity().memberId()).equals(event.audience())
                || event.type() != RealtimeEvent.Type.STOCK_TRADE) {
            return;
        }
        boolean delivered = lifecycle.ordered(ticket.identity().memberId(), () -> {
            if (!subscriptions.containsKey(ticket.id()) || invalidReason(ticket) != null) {
                return false;
            }
            downstream.accept(event);
            return true;
        });
        if (!delivered) {
            closeIfInvalid(ticket);
        }
    }

    private void requireOpen(Ticket ticket) {
        ErrorCode reason = invalidReason(ticket);
        if (reason != null) {
            throw new BusinessException(reason);
        }
        if (!subscriptions.containsKey(ticket.id())) {
            throw new BusinessException(ErrorCode.KIWOOM_UPSTREAM_ERROR);
        }
    }

    private ErrorCode invalidReason(Ticket ticket) {
        Identity identity = ticket.identity();
        if (!sessions.isCurrent(identity)) {
            return ErrorCode.AUTH_REQUIRED;
        }
        boolean connected = members.connectionVersion(identity.memberId()).orElse(-1L) == ticket.version();
        if (!sessions.isCurrent(identity)) {
            return ErrorCode.AUTH_REQUIRED;
        }
        return connected ? null : ErrorCode.KIWOOM_CONNECTION_REQUIRED;
    }

    @EventListener
    void sessionEnded(SessionEnded event) {
        closeMatching(ticket -> ticket.identity().sessionId().equals(event.identity().sessionId()));
    }

    @EventListener
    void passwordReset(PasswordReset event) {
        closeMatching(ticket -> ticket.identity().memberId() == event.memberId());
    }

    @EventListener
    void connectionChanged(ConnectionChanged event) {
        closeMatching(ticket -> ticket.identity().memberId() == event.memberId()
                && ticket.version() == event.previousVersion());
    }

    @Scheduled(fixedDelay = 10_000)
    void clearExpiredSubscriptions() {
        closeMatching(ticket -> true);
    }

    private void closeMatching(Predicate<Ticket> predicate) {
        subscriptions.values().stream().filter(predicate).forEach(this::closeIfInvalid);
    }

    private void closeIfInvalid(Ticket ticket) {
        ErrorCode reason = lifecycle.ordered(ticket.identity().memberId(), () -> {
            if (!subscriptions.containsKey(ticket.id())) {
                return null;
            }
            ErrorCode invalid = invalidReason(ticket);
            if (invalid != null) {
                subscriptions.remove(ticket.id(), ticket);
            }
            return invalid;
        });
        if (reason != null || !subscriptions.containsKey(ticket.id())) {
            cleanup(ticket, reason == null ? null : new BusinessException(reason));
        }
    }

    private void terminate(Ticket ticket, Throwable failure) {
        Throwable reason = lifecycle.ordered(ticket.identity().memberId(), () -> {
            if (!subscriptions.remove(ticket.id(), ticket) || failure == null) {
                return null;
            }
            try {
                ErrorCode invalid = invalidReason(ticket);
                return invalid == null ? failure : new BusinessException(invalid);
            } catch (RuntimeException lookupFailure) {
                // 종료 중 상태 조회에 실패해도 이미 제거한 구독의 정리와 알림은 계속한다.
                return failure;
            }
        });
        cleanup(ticket, reason);
    }

    private void cleanup(Ticket ticket, Throwable reason) {
        Subscription upstream = ticket.upstream().getAndSet(null);
        if (upstream != null) {
            try {
                upstream.close();
            } catch (RuntimeException exception) {
                log.warn("member_realtime_upstream_close_failed");
            }
        }
        if (reason != null) {
            try {
                ticket.ended().accept(reason);
            } catch (RuntimeException exception) {
                log.warn("member_realtime_end_callback_failed");
            }
        }
    }
}
