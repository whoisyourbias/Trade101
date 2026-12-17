package com.trade101.global.sse;

import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.event.EventAudience;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.BooleanSupplier;
import java.util.function.BiConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

@Component
public class SseConnectionRegistry {
    private static final Logger log = LoggerFactory.getLogger(SseConnectionRegistry.class);
    private final ApplicationEventPublisher events;
    private final LongSupplier nanoTime;
    private final Set<Connection> publicConnections = new LinkedHashSet<>();
    private final Map<Long, Connection> memberConnections = new HashMap<>();
    private final Set<MemberRegistration> pendingRegistrations = new HashSet<>();
    private MemberLifecycle memberLifecycle = new MemberLifecycle() {};
    private boolean stopped;

    @Autowired
    public SseConnectionRegistry(ApplicationEventPublisher events) {
        this(events, System::nanoTime);
    }

    SseConnectionRegistry(ApplicationEventPublisher events, LongSupplier nanoTime) {
        this.events = events;
        this.nanoTime = nanoTime;
    }

    public long now() {
        return nanoTime.getAsLong();
    }

    void register(Connection connection) {
        register(connection, null);
    }

    void register(Connection connection, MemberRegistration registration) {
        synchronized (connection) {
            add(connection, registration);
            connection.opening = true;
            publish(new Opened(connection.id, connection.audience, connection.memberStream));
            connection.opening = false;
            if (connection.earlyEnd != null) {
                publish(new Closed(connection.id, connection.audience, connection.earlyEnd, connection.memberStream));
            }
        }
    }

    private synchronized void add(Connection connection, MemberRegistration registration) {
        if (stopped) {
            throw new BusinessException(ErrorCode.SSE_INITIALIZATION_FAILED);
        }
        if (connection.audience.scope() == EventAudience.Scope.SERVICE) {
            publicConnections.add(connection);
        } else {
            if (registration != null && registration.loggedOutOwners.contains(connection.owner)) {
                throw new BusinessException(ErrorCode.SSE_AUTHENTICATION_REQUIRED);
            }
            if (memberConnections.putIfAbsent(connection.audience.memberId(), connection) != null) {
                throw new BusinessException(ErrorCode.SSE_CONNECTION_EXISTS);
            }
            connection.memberStream = new MemberStream(connection.id, connection.owner, now());
            memberLifecycle.opened(connection.memberStream);
        }
    }

    void remove(Connection connection, End end) {
        synchronized (connection) {
            if (!discard(connection, end)) {
                return;
            }
            if (connection.opening) {
                connection.earlyEnd = end;
            } else {
                publish(new Closed(connection.id, connection.audience, end, connection.memberStream));
            }
        }
    }

    private synchronized boolean discard(Connection connection, End reason) {
        if (connection.audience.scope() == EventAudience.Scope.SERVICE) {
            return publicConnections.remove(connection);
        }
        if (!memberConnections.remove(connection.audience.memberId(), connection)) {
            return false;
        }
        connection.memberStream.closedAt = now();
        connection.memberStream.activated.complete(false);
        memberLifecycle.closed(connection.memberStream, reason);
        return true;
    }

    synchronized List<Connection> connections(EventAudience audience) {
        if (audience.scope() == EventAudience.Scope.SERVICE) {
            return List.copyOf(publicConnections);
        }
        Connection connection = memberConnections.get(audience.memberId());
        return available(connection) ? List.of(connection) : List.of();
    }

    synchronized Connection publicConnection(UUID id) {
        return publicConnections.stream().filter(connection -> connection.id.equals(id)).findFirst().orElse(null);
    }

    public synchronized MemberStream currentMemberStream(long memberId) {
        Connection connection = memberConnections.get(memberId);
        return available(connection) ? connection.memberStream : null;
    }

    synchronized Connection memberConnection(long memberId, UUID expected) {
        Connection connection = memberConnections.get(memberId);
        return available(connection) && connection.id.equals(expected) ? connection : null;
    }

    void sendToMember(long memberId, UUID expected, byte[] frame) {
        sendToMember(memberId, expected, frame, () -> true);
    }

    void sendToMember(long memberId, UUID expected, byte[] frame, BooleanSupplier current) {
        sendBatchToMember(memberId, expected, List.of(frame), current);
    }

    void sendBatchToMember(long memberId, UUID expected, List<byte[]> frames, BooleanSupplier current) {
        Connection connection;
        synchronized (this) {
            connection = memberConnection(memberId, expected);
            if (connection == null) {
                return;
            }
            for (byte[] frame : frames) {
                connection.enqueue.accept(frame, current);
            }
        }
        connection.signal.run();
    }

    private boolean available(Connection connection) {
        return connection != null && !connection.memberStream.revoked;
    }

    public synchronized void trackMembers(MemberLifecycle lifecycle) {
        memberLifecycle = lifecycle;
    }

    /** 예약 작업도 레지스트리에 확정된 가입·제거 작업 뒤에 제출한다. */
    public synchronized void afterMemberTransitions(Runnable enqueue) {
        enqueue.run();
    }

    synchronized MemberRegistration beginMemberRegistration() {
        var registration = new MemberRegistration();
        pendingRegistrations.add(registration);
        return registration;
    }

    public void logout(SseMemberIdentity.Owner owner, Runnable enqueueCleanup) {
        Connection toClose;
        synchronized (this) {
            // 인증 계층은 이후의 요청을 거절한다. 여기서는 진행 중인 등록도 함께 무효화한다.
            pendingRegistrations.forEach(registration -> registration.loggedOutOwners.add(owner));
            var current = memberConnections.get(owner.memberId());
            toClose = current != null && current.owner.equals(owner) ? current : null;
            if (toClose != null) {
                toClose.memberStream.revoked = true;
            }
            enqueueCleanup.run();
        }
        if (toClose != null) {
            toClose.shutdown();
        }
    }

    final class MemberRegistration implements AutoCloseable {
        private final Set<SseMemberIdentity.Owner> loggedOutOwners = new HashSet<>();

        @Override
        public void close() {
            synchronized (SseConnectionRegistry.this) {
                pendingRegistrations.remove(this);
            }
        }
    }

    /** 두 콜백은 레지스트리 잠금 아래에서 호출되므로 작업 제출만 수행한다. */
    public interface MemberLifecycle {
        default void opened(MemberStream stream) {}

        default void closed(MemberStream stream, End reason) {}
    }

    public void replaceMemberStream(SseMemberIdentity.Owner owner, UUID previousId) {
        var previous = memberConnection(owner.memberId(), previousId);
        if (previous != null && previous.owner.equals(owner)) {
            previous.reconnectClose.run();
        }
    }

    void sendTerminalToMember(MemberStream stream, byte[] frame) {
        Connection connection = memberConnection(stream.owner.memberId(), stream.id);
        if (connection != null) {
            connection.terminal.accept(frame);
        }
    }

    public void closeMemberStream(MemberStream stream) {
        Connection connection = memberConnection(stream.owner.memberId(), stream.id);
        if (connection != null) {
            connection.shutdown();
        }
    }

    synchronized List<Connection> stop() {
        stopped = true;
        var connections = new ArrayList<>(publicConnections);
        connections.addAll(memberConnections.values());
        return connections;
    }

    private void publish(Object event) {
        try {
            events.publishEvent(event);
        } catch (RuntimeException ignored) {
            log.warn("SSE 연결 상태 통지에 실패했습니다.");
        }
    }

    static final class Connection {
        private final UUID id = UUID.randomUUID();
        private final EventAudience audience;
        private final SseMemberIdentity.Owner owner;
        private final BiConsumer<byte[], BooleanSupplier> enqueue;
        private final Runnable signal;
        private final Runnable shutdown;
        private final Runnable reconnectClose;
        private final Consumer<byte[]> terminal;
        private boolean opening;
        private volatile boolean initialized;

        private volatile PublicSnapshot snapshot;

        void beginSnapshot() {
            snapshot = new PublicSnapshot();
        }

        void initial(byte[] frame) {
            if (snapshot == null || initialized) {
                send(frame);
            } else {
                snapshot.add(frame);
            }
        }

        void live(String key, byte[] frame) {
            if (snapshot == null || !snapshot.merge(key, frame)) {
                send(frame);
            }
        }

        void retain(Set<String> codes) {
            if (snapshot != null) {
                snapshot.retain(codes);
            }
        }

        byte[] pollInitial() {
            return snapshot == null ? null : snapshot.poll();
        }

        void initialized() {
            if (snapshot != null) {
                snapshot.finish();
            }
            initialized = true;
            signal.run();
        }

        boolean isInitialized() {
            return initialized;
        }
        private End earlyEnd;
        private MemberStream memberStream;

        Connection(EventAudience audience, Consumer<byte[]> send, Runnable shutdown) {
            this(audience, audience.memberId() == null ? null : new SseMemberIdentity.Owner(audience.memberId(), ""),
                    send, shutdown);
        }

        Connection(EventAudience audience, SseMemberIdentity.Owner owner, Consumer<byte[]> send, Runnable shutdown) {
            this(audience, owner, send, () -> {}, shutdown);
        }

        Connection(EventAudience audience, SseMemberIdentity.Owner owner, Consumer<byte[]> enqueue,
                Runnable signal, Runnable shutdown) {
            this(audience, owner, (bytes, current) -> {
                if (current.getAsBoolean()) {
                    enqueue.accept(bytes);
                }
            }, signal, shutdown, shutdown);
        }

        Connection(EventAudience audience, SseMemberIdentity.Owner owner, BiConsumer<byte[], BooleanSupplier> enqueue,
                Runnable signal, Runnable shutdown, Runnable reconnectClose) {
            this(audience, owner, enqueue, signal, shutdown, reconnectClose, frame -> {
                enqueue.accept(frame, () -> true);
                signal.run();
                shutdown.run();
            });
        }

        Connection(EventAudience audience, SseMemberIdentity.Owner owner, BiConsumer<byte[], BooleanSupplier> enqueue,
                Runnable signal, Runnable shutdown, Runnable reconnectClose, Consumer<byte[]> terminal) {
            this.terminal = terminal;
            this.audience = audience;
            this.owner = owner;
            this.enqueue = enqueue;
            this.signal = signal;
            this.shutdown = shutdown;
            this.reconnectClose = reconnectClose;
        }

        UUID id() {
            return id;
        }

        void send(byte[] frame) {
            enqueue.accept(frame, () -> true);
            signal.run();
        }

        boolean revoked() {
            return memberStream != null && memberStream.revoked;
        }

        void shutdown() {
            shutdown.run();
        }

        void firstFrameSent() {
            if (memberStream != null) {
                memberStream.activated.complete(true);
            }
        }
    }

    public static final class MemberStream {
        private final UUID id;
        private final SseMemberIdentity.Owner owner;
        private final long openedAt;
        private final CompletableFuture<Boolean> activated = new CompletableFuture<>();
        private volatile Long closedAt;
        private volatile boolean revoked;

        MemberStream(UUID id, SseMemberIdentity.Owner owner, long openedAt) {
            this.id = id;
            this.owner = owner;
            this.openedAt = openedAt;
        }

        public UUID id() { return id; }

        public SseMemberIdentity.Owner owner() { return owner; }

        public long openedAt() { return openedAt; }

        public Long closedAt() { return closedAt; }

        public CompletionStage<Boolean> activation() {
            return activated.minimalCompletionStage();
        }
    }

    public record Opened(UUID id, EventAudience audience, MemberStream memberStream) {}

    public record Closed(UUID id, EventAudience audience, End reason, MemberStream memberStream) {}

    public enum End { COMPLETED, WRITE_FAILED, TIMEOUT, QUEUE_FULL, REPLACED, SHUTDOWN }
}
