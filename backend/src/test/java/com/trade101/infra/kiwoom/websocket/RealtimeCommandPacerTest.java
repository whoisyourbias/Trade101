package com.trade101.infra.kiwoom.websocket;

import com.trade101.infra.kiwoom.support.ManualScheduler;
import com.trade101.infra.kiwoom.websocket.RealtimeCommandPacer.Command;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RealtimeCommandPacerTest {
    private final ManualScheduler scheduler = new ManualScheduler();
    private final RealtimeCommandPacer pacer = new RealtimeCommandPacer(scheduler::now, scheduler, 5);

    @Test
    @DisplayName("같은 앱키·명령은 1초에 5건까지 바로 허가한다")
    void acquire_grantsImmediately_withinLimit() {
        // given
        // when
        List<CompletionStage<Void>> permits = IntStream.range(0, 5)
                .mapToObj(index -> pacer.acquire("member-1", Command.REG).granted())
                .toList();

        // then
        permits.forEach(permit -> assertTrue(permit.toCompletableFuture().isDone()));
    }

    @Test
    @DisplayName("6번째 명령은 가장 오래된 전송 1초 뒤에 허가한다")
    void acquire_waitsUntilOldestPlusOneSecond_limitReached() {
        // given
        pacer.acquire("member-1", Command.REG);
        scheduler.advance(Duration.ofMillis(300));
        IntStream.range(0, 4).forEach(index -> pacer.acquire("member-1", Command.REG));

        // when
        var sixth = pacer.acquire("member-1", Command.REG).granted().toCompletableFuture();
        scheduler.advance(Duration.ofMillis(699));
        boolean beforeWindow = sixth.isDone();
        scheduler.advance(Duration.ofMillis(1));

        // then
        assertFalse(beforeWindow);
        assertTrue(sixth.isDone());
    }

    @Test
    @DisplayName("대기 중인 명령은 들어온 순서대로 허가한다")
    void acquire_grantsInArrivalOrder_severalWaiting() {
        // given
        IntStream.range(0, 5).forEach(index -> pacer.acquire("member-1", Command.REG));
        var first = pacer.acquire("member-1", Command.REG).granted().toCompletableFuture();
        var second = pacer.acquire("member-1", Command.REG).granted().toCompletableFuture();

        // when
        scheduler.advance(Duration.ofSeconds(1));

        // then
        assertTrue(first.isDone());
        assertTrue(second.isDone());
        assertEquals(0, scheduler.pendingCount());
    }

    @Test
    @DisplayName("REG와 REMOVE는 따로 센다")
    void acquire_countsCommandsSeparately_registerLimitReached() {
        // given
        IntStream.range(0, 5).forEach(index -> pacer.acquire("member-1", Command.REG));

        // when
        var remove = pacer.acquire("member-1", Command.REMOVE).granted().toCompletableFuture();

        // then
        assertTrue(remove.isDone());
    }

    @Test
    @DisplayName("다른 앱키는 서로 영향을 주지 않는다")
    void acquire_isolatesAppKeys_otherAppKeyLimitReached() {
        // given
        IntStream.range(0, 5).forEach(index -> pacer.acquire("member-1", Command.REG));

        // when
        var other = pacer.acquire("member-2", Command.REG).granted().toCompletableFuture();

        // then
        assertTrue(other.isDone());
    }

    @Test
    @DisplayName("대기 중에 취소한 허가는 자리를 쓰지 않는다")
    void cancel_releasesNoSlot_permitCancelledWhileWaiting() {
        // given
        IntStream.range(0, 5).forEach(index -> pacer.acquire("member-1", Command.REG));
        var cancelled = pacer.acquire("member-1", Command.REG);
        var next = pacer.acquire("member-1", Command.REG).granted().toCompletableFuture();

        // when
        boolean result = cancelled.cancel();
        scheduler.advance(Duration.ofSeconds(1));
        var afterNext = IntStream.range(0, 4)
                .mapToObj(index -> pacer.acquire("member-1", Command.REG).granted().toCompletableFuture())
                .toList();

        // then
        assertTrue(result);
        assertTrue(cancelled.granted().toCompletableFuture().isCompletedExceptionally());
        assertTrue(next.isDone());
        afterNext.forEach(permit -> assertTrue(permit.isDone()));
    }

    @Test
    @DisplayName("이미 허가된 명령은 취소해도 자리를 돌려받지 않는다")
    void cancel_returnsFalse_permitAlreadyGranted() {
        // given
        var granted = pacer.acquire("member-1", Command.REG);

        // when
        boolean result = granted.cancel();

        // then
        assertFalse(result);
    }

    @Test
    @DisplayName("1 미만의 한도는 만들 수 없다")
    void constructor_rejectsLimit_limitBelowOne() {
        // given
        // when
        // then
        assertThrows(IllegalArgumentException.class, () -> new RealtimeCommandPacer(scheduler::now, scheduler, 0));
    }
}
