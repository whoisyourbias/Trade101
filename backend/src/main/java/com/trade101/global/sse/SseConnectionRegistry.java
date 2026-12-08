package com.trade101.global.sse;

import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.event.EventAudience;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

@Component
public class SseConnectionRegistry {
    private static final Logger log = LoggerFactory.getLogger(SseConnectionRegistry.class);
    private final ApplicationEventPublisher events;
    private final LongSupplier nanoTime;
    private final Set<Connection> publicConnections = new LinkedHashSet<>();
    private final Map<Long, Connection> memberConnections = new HashMap<>();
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
        synchronized (connection) {
            add(connection);
            connection.opening = true;
            publish(new Opened(connection.id, connection.audience, connection.memberStream));
            connection.opening = false;
            if (connection.earlyEnd != null) {
                publish(new Closed(connection.id, connection.audience, connection.earlyEnd, connection.memberStream));
            }
        }
    }

    private synchronized void add(Connection connection) {
        if (stopped) {
            throw new BusinessException(ErrorCode.SSE_INITIALIZATION_FAILED);
        }
        if (connection.audience.scope() == EventAudience.Scope.SERVICE) {
            publicConnections.add(connection);
        } else {
            if (memberConnections.putIfAbsent(connection.audience.memberId(), connection) != null) {
                throw new BusinessException(ErrorCode.SSE_CONNECTION_EXISTS);
            }
            connection.memberStream = new MemberStream(connection.id, connection.owner, now());
        }
    }

    void remove(Connection connection, End end) {
        synchronized (connection) {
            if (!discard(connection)) {
                return;
            }
            if (connection.opening) {
                connection.earlyEnd = end;
            } else {
                publish(new Closed(connection.id, connection.audience, end, connection.memberStream));
            }
        }
    }

    private synchronized boolean discard(Connection connection) {
        if (connection.audience.scope() == EventAudience.Scope.SERVICE) {
            return publicConnections.remove(connection);
        }
        if (!memberConnections.remove(connection.audience.memberId(), connection)) {
            return false;
        }
        connection.memberStream.closedAt = now();
        return true;
    }

    synchronized List<Connection> connections(EventAudience audience) {
        if (audience.scope() == EventAudience.Scope.SERVICE) {
            return List.copyOf(publicConnections);
        }
        Connection connection = memberConnections.get(audience.memberId());
        return connection == null ? List.of() : List.of(connection);
    }

    public synchronized MemberStream currentMemberStream(long memberId) {
        Connection connection = memberConnections.get(memberId);
        return connection == null ? null : connection.memberStream;
    }

    synchronized Connection memberConnection(long memberId, UUID expected) {
        Connection connection = memberConnections.get(memberId);
        return connection != null && connection.id.equals(expected) ? connection : null;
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
        private final Consumer<byte[]> send;
        private final Runnable shutdown;
        private boolean opening;
        private End earlyEnd;
        private MemberStream memberStream;

        Connection(EventAudience audience, Consumer<byte[]> send, Runnable shutdown) {
            this(audience, audience.memberId() == null ? null : new SseMemberIdentity.Owner(audience.memberId(), ""),
                    send, shutdown);
        }

        Connection(EventAudience audience, SseMemberIdentity.Owner owner, Consumer<byte[]> send, Runnable shutdown) {
            this.audience = audience;
            this.owner = owner;
            this.send = send;
            this.shutdown = shutdown;
        }

        UUID id() {
            return id;
        }

        void send(byte[] frame) {
            send.accept(frame);
        }

        void shutdown() {
            shutdown.run();
        }
    }

    public static final class MemberStream {
        private final UUID id;
        private final SseMemberIdentity.Owner owner;
        private final long openedAt;
        private volatile Long closedAt;

        MemberStream(UUID id, SseMemberIdentity.Owner owner, long openedAt) {
            this.id = id;
            this.owner = owner;
            this.openedAt = openedAt;
        }

        public UUID id() { return id; }

        public SseMemberIdentity.Owner owner() { return owner; }

        public long openedAt() { return openedAt; }

        public Long closedAt() { return closedAt; }
    }

    public record Opened(UUID id, EventAudience audience, MemberStream memberStream) {}

    public record Closed(UUID id, EventAudience audience, End reason, MemberStream memberStream) {}

    public enum End { COMPLETED, WRITE_FAILED, TIMEOUT, QUEUE_FULL, SHUTDOWN }
}
