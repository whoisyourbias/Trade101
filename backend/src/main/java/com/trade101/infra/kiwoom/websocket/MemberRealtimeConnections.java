package com.trade101.infra.kiwoom.websocket;

import com.trade101.domain.member.gateway.MemberKiwoomCredentialPolicy;
import com.trade101.domain.stock.gateway.RealtimeSubscriptionGateway;
import com.trade101.domain.stock.gateway.StockTradeReceived;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.event.EventAudience;
import com.trade101.global.sse.RealtimeMemberLogout;
import com.trade101.global.sse.SseConnectionRegistry;
import com.trade101.global.sse.SseConnectionRegistry.MemberStream;
import com.trade101.global.sse.SseEventPublisher;
import com.trade101.global.sse.SseMemberIdentity.Owner;
import com.trade101.infra.kiwoom.adapter.KiwoomRealtimeAdapter;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
class MemberRealtimeConnections implements RealtimeSubscriptionGateway {
    private static final long GRACE = Duration.ofSeconds(30).toNanos();
    private static final int MAX_PENDING_COMMANDS = 32;
    private static final String GROUP = "1";

    private final MemberKiwoomCredentialPolicy policy;
    private final KiwoomRealtimeClientFactory clients;
    private final KiwoomCredentialProvider credentials;
    private final SseConnectionRegistry registry;
    private final SseEventPublisher publisher;
    private final KiwoomRealtimeAdapter adapter = new KiwoomRealtimeAdapter();
    private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1);
    private final Map<Long, Slot> members = new HashMap<>();
    private boolean stopping;

    MemberRealtimeConnections(KiwoomRealtimeClientFactory clients, KiwoomCredentialProvider credentials,
            SseConnectionRegistry registry, SseEventPublisher publisher, MemberKiwoomCredentialPolicy policy) {
        this.policy = policy;
        this.clients = clients;
        this.credentials = credentials;
        this.registry = registry;
        this.publisher = publisher;
        worker.setRemoveOnCancelPolicy(true);
        worker.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        registry.trackMembers(new SseConnectionRegistry.MemberLifecycle() {
            @Override
            public void opened(MemberStream stream) {
                submit(() -> attach(stream));
            }

            @Override
            public void closed(MemberStream stream, SseConnectionRegistry.End reason) {
                submit(() -> disconnected(stream, reason));
            }
        });
    }

    @EventListener
    void logout(RealtimeMemberLogout event) {
        Owner owner = event.owner();
        registry.logout(owner, () -> submit(() -> {
            var slot = members.get(owner.memberId());
            if (slot != null && slot.stream.owner().equals(owner)) {
                close(slot, true);
            }
        }));
    }

    private void attach(MemberStream stream) {
        long memberId = stream.owner().memberId();
        if (stopping) {
            return;
        }
        Slot slot = members.get(memberId);
        if (slot == null) {
            if (registry.currentMemberStream(memberId) == stream) {
                stream.activation().thenAccept(ready -> {
                    if (ready) {
                        submit(() -> start(stream));
                    }
                });
            }
            return;
        }
        if (slot.closing) {
            slot.replacement = stream;
        } else if (slot.stream != stream) {
            Long closedAt = slot.stream.closedAt();
            if (closedAt != null && stream.openedAt() - closedAt < GRACE
                    && slot.client.canReuse()) {
                cancelExpiry(slot);
                slot.stream = stream;
            } else {
                slot.replacement = stream;
                close(slot, false);
            }
        }
    }

    private void start(MemberStream stream) {
        long memberId = stream.owner().memberId();
        if (stopping || members.containsKey(memberId) || registry.currentMemberStream(memberId) != stream) {
            return;
        }

        KiwoomCredential credential;
        try {
            credential = credentials.getMemberCredential(memberId);
            if (policy.conflictsWithService(credential.appKey())) {
                registry.closeMemberStream(stream);
                return;
            }
        } catch (RuntimeException unavailable) {
            registry.closeMemberStream(stream);
            return;
        }

        if (registry.currentMemberStream(memberId) != stream) {
            return;
        }

        var slot = new Slot(stream);
        slot.client = clients.create(credential, new KiwoomWebSocketClient.Events() {
            @Override
            public void real(JsonNode message) {
                Instant receivedAt = Instant.now();
                int approvedAccounts = slot.approvedAccountTypes();
                MemberStream target = registry.currentMemberStream(memberId);
                if (target != null) {
                    submit(() -> receive(slot, target, message, receivedAt, approvedAccounts));
                }
            }
        });
        members.put(memberId, slot);
        slot.client.termination().whenComplete((result, error) -> submit(() -> finished(slot)));
        slot.client.connect();
        slot.client.authentication()
                .thenComposeAsync(ignored -> registerAccount(slot, "00"), worker)
                .thenComposeAsync(ignored -> registerAccount(slot, "04"), worker)
                .whenCompleteAsync((result, error) -> {
                    if (error != null) {
                        close(slot, true);
                    }
                }, worker);
    }

    private CompletionStage<Void> registerAccount(Slot slot, String type) {
        if (slot.closing) {
            return CompletableFuture.failedFuture(new BusinessException(ErrorCode.REALTIME_SUBSCRIPTION_NOT_READY));
        }
        synchronized (slot) {
            // REG 응답 직후에 REAL이 와도 등록 Future를 조회할 수 있게 같은 경계에서 저장한다.
            var registration = slot.client.register(GROUP, "1", List.of(""), List.of(type)).toCompletableFuture();
            if ("00".equals(type)) {
                slot.orderRegistration = registration;
            } else {
                slot.holdingRegistration = registration;
            }
            return registration;
        }
    }

    private void disconnected(MemberStream stream, SseConnectionRegistry.End reason) {
        long memberId = stream.owner().memberId();
        Slot slot = members.get(memberId);
        if (slot == null || slot.stream != stream || slot.closing) {
            return;
        }
        if (reason == SseConnectionRegistry.End.SHUTDOWN) {
            close(slot, true);
            return;
        }
        scheduleExpiry(slot, stream);
    }

    private void scheduleExpiry(Slot slot, MemberStream detached) {
        long remaining = Math.max(0, GRACE - (registry.now() - detached.closedAt()));
        slot.expiry = worker.schedule(
                () -> registry.afterMemberTransitions(() -> submit(() -> expire(slot, detached))),
                remaining, TimeUnit.NANOSECONDS);
    }

    private void expire(Slot slot, MemberStream detached) {
        if (slot.closing || slot.stream != detached) {
            return;
        }
        if (registry.now() - detached.closedAt() >= GRACE) {
            close(slot, false);
        } else {
            scheduleExpiry(slot, detached);
        }
    }

    @Override
    public CompletionStage<Void> change(Owner owner, String stockCode, boolean subscribed, RequestLifetime lifetime) {
        var result = new CompletableFuture<Void>();
        var stream = registry.currentMemberStream(owner.memberId());
        if (stream == null || !stream.owner().equals(owner)) {
            reject(result);
            return result;
        }
        if (!submit(() -> enqueue(owner.memberId(), new Command(stream, stockCode, subscribed, lifetime, result)))) {
            reject(result);
        }
        return result;
    }

    private void enqueue(long memberId, Command command) {
        if (command.discardIfExpired()) {
            return;
        }
        Slot slot = members.get(memberId);
        if (slot == null || !eligible(slot, command.stream)) {
            reject(command.result);
            return;
        }
        slot.commands.removeIf(Command::discardIfExpired);
        if (slot.commands.size() >= MAX_PENDING_COMMANDS) {
            command.result.completeExceptionally(new BusinessException(ErrorCode.REALTIME_SUBSCRIPTION_BUSY));
            return;
        }

        slot.commands.add(command);
        if (slot.commands.size() == 1) {
            process(slot);
        }
    }

    private void process(Slot slot) {
        while (!slot.commands.isEmpty()) {
            var command = slot.commands.element();
            if (!eligible(slot, command.stream)) {
                reject(command.result);
                slot.commands.remove();
            } else if (!command.lifetime.tryStart()) {
                command.result.cancel(false);
                slot.commands.remove();
            } else if (slot.symbols.contains(command.code) == command.subscribe) {
                command.result.complete(null);
                slot.commands.remove();
            } else {
                List<String> codes = List.of(command.code);
                List<String> types = List.of("0B");
                CompletionStage<Void> sent = command.subscribe
                        ? slot.client.register(GROUP, "1", codes, types) : slot.client.remove(GROUP, codes, types);
                sent.whenComplete((value, error) -> submit(() -> complete(slot, command, error)));
                return;
            }
        }
    }

    private void complete(Slot slot, Command command, Throwable error) {
        if (slot.closing || slot.commands.peek() != command) {
            return;
        }
        slot.commands.remove();
        if (error != null) {
            command.result.completeExceptionally(new BusinessException(ErrorCode.KIWOOM_UPSTREAM_ERROR));
        } else {
            if (command.subscribe) {
                slot.symbols.add(command.code);
            } else {
                slot.symbols.remove(command.code);
            }
            if (eligible(slot, command.stream)) {
                command.result.complete(null);
            } else {
                reject(command.result);
            }
        }
        process(slot);
    }

    private boolean eligible(Slot slot, MemberStream stream) {
        return slot.approvedAccountTypes() == 2 && isCurrent(slot, stream);
    }

    private boolean isCurrent(Slot slot, MemberStream stream) {
        return !slot.closing && slot.stream == stream
                && registry.currentMemberStream(stream.owner().memberId()) == stream
                && slot.client.isAuthenticated();
    }

    private void receive(Slot slot, MemberStream target, JsonNode message, Instant receivedAt, int approvedAccounts) {
        if (!isCurrent(slot, target)) {
            return;
        }
        var audience = EventAudience.member(target.owner().memberId());
        for (var event : adapter.convert(message, audience, receivedAt).events()) {
            boolean approved = switch (event.type()) {
                case ORDER_UPDATE -> approvedAccounts >= 1;
                case HOLDING_UPDATE -> approvedAccounts == 2;
                case STOCK_TRADE -> slot.symbols.contains(((StockTradeReceived) event.data()).subscriptionCode());
            };
            if (approved) {
                publisher.publishToMember(event, target.id());
            }
        }
    }

    private void close(Slot slot, boolean closeStream) {
        if (slot.closing) {
            return;
        }
        slot.closing = true;
        cancelExpiry(slot);
        slot.symbols.clear();
        slot.commands.forEach(command -> reject(command.result));
        slot.commands.clear();
        if (closeStream) {
            registry.closeMemberStream(slot.stream);
        }
        slot.client.close();
    }

    private void finished(Slot slot) {
        long memberId = slot.stream.owner().memberId();
        close(slot, true);
        members.remove(memberId, slot);
        if (slot.replacement != null) {
            attach(slot.replacement);
        }
    }

    private void cancelExpiry(Slot slot) {
        if (slot.expiry != null) {
            slot.expiry.cancel(false);
            slot.expiry = null;
        }
    }

    private void reject(CompletableFuture<Void> result) {
        result.completeExceptionally(new BusinessException(ErrorCode.REALTIME_SUBSCRIPTION_NOT_READY));
    }

    private boolean submit(Runnable task) {
        try {
            worker.execute(task);
            return true;
        } catch (RejectedExecutionException ignored) {
            return false;
        }
    }

    @PreDestroy
    void stop() {
        submit(() -> {
            stopping = true;
            members.values().forEach(slot -> close(slot, true));
        });
        worker.shutdown();
    }

    private static final class Slot {
        private MemberStream stream;
        private MemberStream replacement;
        private KiwoomWebSocketClient client;
        private final Set<String> symbols = new HashSet<>();
        private final ArrayDeque<Command> commands = new ArrayDeque<>();
        private ScheduledFuture<?> expiry;
        private CompletableFuture<Void> orderRegistration;
        private CompletableFuture<Void> holdingRegistration;
        private boolean closing;

        private Slot(MemberStream stream) {
            this.stream = stream;
        }

        private synchronized int approvedAccountTypes() {
            if (approved(holdingRegistration)) {
                return 2;
            }
            return approved(orderRegistration) ? 1 : 0;
        }

        private static boolean approved(CompletableFuture<Void> registration) {
            return registration != null && registration.isDone() && !registration.isCompletedExceptionally();
        }
    }

    private record Command(MemberStream stream, String code, boolean subscribe, RequestLifetime lifetime,
                           CompletableFuture<Void> result) {
        private boolean discardIfExpired() {
            if (!lifetime.isExpired()) {
                return false;
            }
            result.cancel(false);
            return true;
        }
    }
}
