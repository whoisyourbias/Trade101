package com.trade101.domain.stock.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.trade101.domain.member.repository.MemberRepository;
import com.trade101.domain.member.service.MemberKiwoomConnectionService.ConnectionChanged;
import com.trade101.domain.member.service.MemberLifecycle;
import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.member.service.MemberSessionService.SessionEnded;
import com.trade101.domain.member.service.PasswordResetService.PasswordReset;
import com.trade101.domain.stock.gateway.MemberRealtimeGateway;
import com.trade101.global.event.EventAudience;
import com.trade101.global.event.RealtimeEvent;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class MemberRealtimeSubscriptionTest {
    @Test
    @DisplayName("로그아웃·만료는 해당 로그인만 중단하고 재설정·연결 변경은 이전 구독을 모두 차단한다")
    void subscribe_dropsQueuedEvents_whenAuthenticationOrConnectionEnds() {
        // given
        var first = new Identity(1, 0, "browser-a");
        var second = new Identity(1, 0, "browser-b");
        var other = new Identity(2, 0, "browser-c");
        var active = new HashSet<>(List.of(first, second, other));
        var sessions = mock(MemberSessionService.class);
        when(sessions.isCurrent(any())).thenAnswer(inv -> active.contains(inv.getArgument(0)));
        var members = mock(MemberRepository.class);
        when(members.connectionVersion(anyLong())).thenReturn(Optional.of(1L));
        var pending = new ArrayList<Consumer<RealtimeEvent>>();
        var closures = new AtomicInteger();
        MemberRealtimeGateway gateway = (member, version, symbols, allowed, data, ended) -> {
            pending.add(data);
            return closures::incrementAndGet;
        };
        var service = new MemberRealtimeSubscriptionService(sessions, new MemberLifecycle(), members, gateway);
        var counts = List.of(new AtomicInteger(), new AtomicInteger(), new AtomicInteger());
        service.subscribe(first, List.of("005930"), event -> counts.get(0).incrementAndGet(), failure -> {});
        service.subscribe(second, List.of("005930"), event -> counts.get(1).incrementAndGet(), failure -> {});
        service.subscribe(other, List.of("005930"), event -> counts.get(2).incrementAndGet(), failure -> {});
        RealtimeEvent event = RealtimeEvent.of(EventAudience.member(1), Instant.EPOCH,
                () -> RealtimeEvent.Type.STOCK_TRADE);

        // when
        active.remove(first);
        service.sessionEnded(new SessionEnded(first));
        pending.get(0).accept(event);
        pending.get(1).accept(event);
        pending.get(2).accept(event);
        var otherEvent = RealtimeEvent.of(EventAudience.member(2), Instant.EPOCH,
                () -> RealtimeEvent.Type.STOCK_TRADE);
        pending.get(2).accept(otherEvent);

        // then
        assertThat(counts.get(0)).hasValue(0);
        assertThat(counts.get(1)).hasValue(1);
        assertThat(counts.get(2)).hasValue(1);

        // when
        active.remove(second);
        pending.get(1).accept(event);
        service.clearExpiredSubscriptions();
        active.add(first);
        active.add(second);
        service.subscribe(first, List.of("005930"), value -> counts.get(0).incrementAndGet(), failure -> {});
        service.subscribe(second, List.of("005930"), value -> counts.get(1).incrementAndGet(), failure -> {});
        active.remove(first);
        active.remove(second);
        service.passwordReset(new PasswordReset(1));
        pending.get(3).accept(event);
        pending.get(4).accept(event);

        // then
        assertThat(counts.get(0)).hasValue(0);
        assertThat(counts.get(1)).hasValue(1);

        // when
        active.add(second);
        service.subscribe(second, List.of("005930"), value -> counts.get(1).incrementAndGet(), failure -> {});
        when(members.connectionVersion(1L)).thenReturn(Optional.of(2L));
        service.connectionChanged(new ConnectionChanged(1L, 1L));
        pending.get(5).accept(event);
        pending.get(2).accept(otherEvent);

        // then
        assertThat(counts.get(1)).hasValue(1);
        assertThat(counts.get(2)).hasValue(2);
        assertThat(closures).hasValue(5);
    }
}
