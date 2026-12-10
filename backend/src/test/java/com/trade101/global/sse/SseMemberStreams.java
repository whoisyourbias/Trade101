package com.trade101.global.sse;

import com.trade101.global.event.EventAudience;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/** 다른 패키지의 테스트가 HTTP 없이 회원 SSE를 열고 닫을 수 있게 레지스트리의 패키지 내부 API를 감싼다. */
public final class SseMemberStreams {
    private SseMemberStreams() {
    }

    public static SseConnectionRegistry registry(LongSupplier nanoTime) {
        return new SseConnectionRegistry(event -> {}, nanoTime);
    }

    /** 첫 프레임 전송까지 끝난 회원 SSE를 연다. */
    public static Handle open(SseConnectionRegistry registry, long memberId, String login) {
        var owner = new SseMemberIdentity.Owner(memberId, login);
        var handle = new Handle(registry, owner);
        handle.connection = new SseConnectionRegistry.Connection(EventAudience.member(memberId), owner,
                frame -> handle.frames.add(new String(frame, StandardCharsets.UTF_8)), () -> {},
                handle::serverClose);
        registry.register(handle.connection);
        handle.connection.firstFrameSent();
        return handle;
    }

    public static final class Handle {
        private final SseConnectionRegistry registry;
        private final SseMemberIdentity.Owner owner;
        private final List<String> frames = new CopyOnWriteArrayList<>();
        private final AtomicBoolean serverClosed = new AtomicBoolean();
        private SseConnectionRegistry.Connection connection;

        private Handle(SseConnectionRegistry registry, SseMemberIdentity.Owner owner) {
            this.registry = registry;
            this.owner = owner;
        }

        public SseConnectionRegistry.MemberStream stream() {
            return registry.currentMemberStream(owner.memberId());
        }

        public SseMemberIdentity.Owner owner() {
            return owner;
        }

        /** 브라우저 쪽에서 SSE가 끊긴 상황. */
        public void disconnect() {
            registry.remove(connection, SseConnectionRegistry.End.COMPLETED);
        }

        public boolean closedByServer() {
            return serverClosed.get();
        }

        public List<String> events(String name) {
            return frames.stream().filter(frame -> frame.startsWith("event: " + name + "\n")).toList();
        }

        /** {@code realtime-status} 프레임의 status 값을 받은 순서대로 돌려준다. */
        public List<String> statuses() {
            return events("realtime-status").stream()
                    .map(frame -> frame.replaceAll("(?s).*\"status\":\"([A-Z]+)\".*", "$1"))
                    .toList();
        }

        private void serverClose() {
            if (serverClosed.compareAndSet(false, true)) {
                registry.remove(connection, SseConnectionRegistry.End.COMPLETED);
            }
        }
    }
}
