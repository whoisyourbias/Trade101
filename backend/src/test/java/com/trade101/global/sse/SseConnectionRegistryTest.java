package com.trade101.global.sse;

import com.trade101.global.error.BusinessException;
import com.trade101.global.event.EventAudience;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SseConnectionRegistryTest {
    @Test
    @DisplayName("중복 회원 등록은 시작 통지를 보내지 않는다")
    void register_rejectsDuplicateWithNoNotice_memberAlreadyConnected() {
        // given
        var events = new ArrayList<Object>();
        var registry = new SseConnectionRegistry(events::add);
        var member = EventAudience.member(1);
        registry.register(new SseConnectionRegistry.Connection(member, frame -> {}, () -> {}));

        // when
        assertThrows(BusinessException.class,
                () -> registry.register(new SseConnectionRegistry.Connection(member, frame -> {}, () -> {})));

        // then
        assertEquals(1, events.size());
        assertInstanceOf(SseConnectionRegistry.Opened.class, events.get(0));
    }

    @Test
    @DisplayName("종료가 겹쳐도 통지는 한 번만 보내고 재접속한 회원을 유지한다")
    void remove_keepsReplacementAndNotifiesOnce_closeAndTimeoutCompete() {
        // given
        var events = new ArrayList<Object>();
        var registry = new SseConnectionRegistry(events::add);
        var member = EventAudience.member(1);
        var first = new SseConnectionRegistry.Connection(member, frame -> {}, () -> {});
        var replacement = new SseConnectionRegistry.Connection(member, frame -> {}, () -> {});
        registry.register(first);

        // when
        CompletableFuture.allOf(
                CompletableFuture.runAsync(() -> registry.remove(first, SseConnectionRegistry.End.COMPLETED)),
                CompletableFuture.runAsync(() -> registry.remove(first, SseConnectionRegistry.End.TIMEOUT))).join();
        registry.register(replacement);
        registry.remove(first, SseConnectionRegistry.End.WRITE_FAILED);

        // then
        assertEquals(3, events.size());
        assertEquals(first.id(), assertInstanceOf(SseConnectionRegistry.Opened.class, events.get(0)).id());
        assertEquals(first.id(), assertInstanceOf(SseConnectionRegistry.Closed.class, events.get(1)).id());
        assertEquals(replacement.id(), assertInstanceOf(SseConnectionRegistry.Opened.class, events.get(2)).id());
        assertEquals(List.of(replacement), registry.connections(member));
    }

    @Test
    @DisplayName("시작 통지 처리 중 종료되어도 시작 통지가 먼저 전달된다")
    void register_notifiesOpenBeforeClose_connectionEndsInOpenListener() {
        // given
        var events = new ArrayList<Object>();
        var connection = new SseConnectionRegistry.Connection(EventAudience.service(), frame -> {}, () -> {});
        var currentRegistry = new AtomicReference<SseConnectionRegistry>();
        var registry = new SseConnectionRegistry(event -> {
            if (event instanceof SseConnectionRegistry.Opened) {
                currentRegistry.get().remove(connection, SseConnectionRegistry.End.COMPLETED);
            }
            events.add(event);
        });
        currentRegistry.set(registry);

        // when
        registry.register(connection);

        // then
        assertEquals(2, events.size());
        assertInstanceOf(SseConnectionRegistry.Opened.class, events.get(0));
        assertInstanceOf(SseConnectionRegistry.Closed.class, events.get(1));
        assertTrue(registry.connections(EventAudience.service()).isEmpty());
    }

}
