package com.trade101.infra.kiwoom.websocket;

import com.trade101.domain.stock.gateway.RealtimeStatusChanged;
import com.trade101.domain.stock.gateway.RealtimeSubscriptionGateway;
import com.trade101.domain.stock.gateway.StockTradeReceived;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.event.EventAudience;
import com.trade101.global.event.RealtimeEvent;
import com.trade101.global.sse.RealtimeMemberLogout;
import com.trade101.global.sse.SseConnectionRegistry;
import com.trade101.global.sse.SseConnectionRegistry.MemberStream;
import com.trade101.global.sse.SseEventPublisher;
import com.trade101.global.sse.SseMemberIdentity.Owner;
import com.trade101.infra.kiwoom.adapter.KiwoomRealtimeAdapter;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.DoubleSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 회원별 키움 실시간 연결. 키움 연결이 끊겨도 회원 SSE와 원하는 구독 목록을 유지하고,
 * 다시 연결해 {@code 00} → {@code 04} → 종목 묶음 순서로 복원한다. 상태는 작업자 스레드 하나에서만 바꾼다.
 */
@Component
class MemberRealtimeConnections implements RealtimeSubscriptionGateway {
    enum State { CONNECTING, READY, RECOVERING }

    private static final Logger log = LoggerFactory.getLogger(MemberRealtimeConnections.class);
    private static final long GRACE = Duration.ofSeconds(30).toNanos();
    private static final int MAX_PENDING_COMMANDS = 32;
    private static final String GROUP = "1";
    private static final List<String> STOCK_TYPES = List.of("0B");
    // 105110은 앱키 기준 1초 창이 비워져야 풀리므로 1초보다 조금 더 기다린다.
    private static final long RATE_LIMIT_RETRY = Duration.ofMillis(1_100).toNanos();

    private final KiwoomRealtimeClientFactory clients;
    private final KiwoomCredentialProvider credentials;
    private final SseConnectionRegistry registry;
    private final SseEventPublisher publisher;
    private final RealtimeCommandPacer pacer;
    private final int maxStocks;
    private final DoubleSupplier random;
    private final KiwoomRealtimeAdapter adapter = new KiwoomRealtimeAdapter();
    private final ScheduledExecutorService worker;
    private final boolean ownsWorker;
    private final Map<EventAudience, Map<String, RealtimeEvent>> latest = new ConcurrentHashMap<>();
    private final Map<Long, Slot> members = new HashMap<>();
    private boolean stopping;

    @Autowired
    MemberRealtimeConnections(KiwoomRealtimeClientFactory clients, KiwoomCredentialProvider credentials,
            SseConnectionRegistry registry, SseEventPublisher publisher, RealtimeCommandPacer pacer,
            KiwoomProperties properties) {
        this(clients, credentials, registry, publisher, pacer, properties.getRealtime().getMaxStocksPerConnection(),
                defaultWorker(), null, true);
    }

    MemberRealtimeConnections(KiwoomRealtimeClientFactory clients, KiwoomCredentialProvider credentials,
            SseConnectionRegistry registry, SseEventPublisher publisher, RealtimeCommandPacer pacer, int maxStocks,
            ScheduledExecutorService worker, DoubleSupplier random) {
        this(clients, credentials, registry, publisher, pacer, maxStocks, worker, random, false);
    }

    private MemberRealtimeConnections(KiwoomRealtimeClientFactory clients, KiwoomCredentialProvider credentials,
            SseConnectionRegistry registry, SseEventPublisher publisher, RealtimeCommandPacer pacer, int maxStocks,
            ScheduledExecutorService worker, DoubleSupplier random, boolean ownsWorker) {
        this.clients = clients;
        this.credentials = credentials;
        this.registry = registry;
        this.publisher = publisher;
        this.pacer = pacer;
        this.maxStocks = maxStocks;
        this.worker = worker;
        this.random = random;
        this.ownsWorker = ownsWorker;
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

    private static ScheduledExecutorService defaultWorker() {
        var worker = new ScheduledThreadPoolExecutor(1, task -> {
            Thread thread = new Thread(task, "kiwoom-member-realtime");
            thread.setDaemon(true);
            return thread;
        });
        worker.setRemoveOnCancelPolicy(true);
        worker.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        return worker;
    }

    @EventListener
    void logout(RealtimeMemberLogout event) {
        Owner owner = event.owner();
        registry.logout(owner, () -> submit(() -> {
            var slot = members.get(owner.memberId());
            if (slot != null && slot.stream.owner().equals(owner)) {
                close(slot, true, "LOGOUT");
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
            // 유예 안에 다시 열린 SSE는 복구 중인 연결과 원하는 목록까지 그대로 이어받는다.
            if (closedAt != null && stream.openedAt() - closedAt < GRACE
                    && (slot.state == State.RECOVERING || slot.client.canReuse())) {
                cancelExpiry(slot);
                slot.stream = stream;
                if (slot.announced == RealtimeStatusChanged.Status.RECOVERING) {
                    publisher.publishToMember(status(slot, RealtimeStatusChanged.Status.RECOVERING), stream.id());
                }
            } else {
                slot.replacement = stream;
                close(slot, false, "REPLACED");
            }
        }
    }

    private void start(MemberStream stream) {
        long memberId = stream.owner().memberId();
        if (stopping || members.containsKey(memberId) || registry.currentMemberStream(memberId) != stream) {
            return;
        }
        KiwoomCredential credential = usableCredential(memberId, null);
        if (credential == null) {
            registry.closeMemberStream(stream);
            return;
        }
        if (registry.currentMemberStream(memberId) != stream) {
            return;
        }
        var slot = new Slot(stream, credential, new RealtimeReconnectPolicy(
                random == null ? () -> java.util.concurrent.ThreadLocalRandom.current().nextDouble() : random));
        members.put(memberId, slot);
        connect(slot);
    }

    /** 회원 키를 다시 읽는다. 없거나 공용 앱키와 같거나 시작 때와 버전이 다르면 {@code null}이다. */
    private KiwoomCredential usableCredential(long memberId, KiwoomCredential previous) {
        try {
            var credential = credentials.getMemberCredential(memberId);
            if (credentials.getServiceCredential().appKey().equals(credential.appKey())) {
                return null;
            }
            if (previous != null && previous.memberScope() != null
                    && !previous.memberScope().equals(credential.memberScope())) {
                return null;
            }
            return credential;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private static boolean current(KiwoomCredential credential) {
        return credential.current() == null || credential.current().getAsBoolean();
    }

    private void connect(Slot slot) {
        long generation = ++slot.generation;
        long memberId = slot.memberId();
        slot.resetConnection();
        slot.live = true;
        slot.client = clients.create(slot.credential, new KiwoomWebSocketClient.Events() {
            @Override
            public void real(JsonNode message) {
                Instant receivedAt = Instant.now();
                int approvedAccounts = slot.approvedAccountTypes(generation);
                MemberStream target = registry.currentMemberStream(memberId);
                submit(() -> receive(slot, generation, target, message, receivedAt, approvedAccounts));
            }
        });
        var connecting = slot.client;
        connecting.authentication().whenComplete((ignored, error) -> submit(() -> {
            if (error == null) {
                authenticated(slot, generation);
            } else if (generation == slot.generation) {
                slot.lastFailure = error;
            }
        }));
        connecting.termination().whenComplete((result, error) -> submit(() -> finished(slot, generation)));
        connecting.connect();
    }

    private void authenticated(Slot slot, long generation) {
        if (stale(slot, generation)) {
            return;
        }
        slot.policy.authenticated();
        registerAccount(slot, generation, "00");
    }

    private void registerAccount(Slot slot, long generation, String type) {
        paced(slot, generation, RealtimeCommandPacer.Command.REG, () -> {
            CompletionStage<Void> registration;
            synchronized (slot) {
                // REG 응답 직후에 REAL이 와도 수신 스레드에서 승인 여부를 볼 수 있게 같은 경계에서 저장한다.
                var future = slot.client.register(GROUP, "1", List.of(""), List.of(type)).toCompletableFuture();
                if ("00".equals(type)) {
                    slot.orderRegistration = future;
                } else {
                    slot.holdingRegistration = future;
                }
                registration = future;
            }
            registration.whenComplete((ignored, error) -> submit(() ->
                    accountRegistered(slot, generation, type, error)));
        });
    }

    private void accountRegistered(Slot slot, long generation, String type, Throwable error) {
        if (stale(slot, generation)) {
            return;
        }
        if (error != null) {
            var rejection = subscriptionRejection(error);
            if (rejection == KiwoomWebSocketClient.SubscriptionRejection.RATE_LIMITED) {
                log.warn("회원 {} 키움 계좌 등록 거절, 분류 {}", slot.memberId(), rejection);
                retryLater(slot, generation, () -> registerAccount(slot, generation, type));
            } else if (rejection != KiwoomWebSocketClient.SubscriptionRejection.NONE) {
                // 계좌 구독 거절은 다시 보내도 같으므로 멈춘다(최초 연결과 같은 규칙).
                log.warn("회원 {} 키움 계좌 등록 거절, 분류 {}", slot.memberId(), rejection);
                closeUnavailable(slot, "ACCOUNT_REJECTED");
            }
            // 응답 시간 초과·단절은 연결 종료 처리에서 재연결한다.
            return;
        }
        if ("00".equals(type)) {
            registerAccount(slot, generation, "04");
        } else if (slot.desired.isEmpty()) {
            ready(slot, Set.of());
        } else {
            registerStocks(slot, generation, List.copyOf(slot.desired));
        }
    }

    private void registerStocks(Slot slot, long generation, List<String> snapshot) {
        paced(slot, generation, RealtimeCommandPacer.Command.REG, () -> slot.client
                .register(GROUP, "1", snapshot, STOCK_TYPES)
                .whenComplete((ignored, error) -> submit(() -> stocksRegistered(slot, generation, snapshot, error))));
    }

    private void stocksRegistered(Slot slot, long generation, List<String> snapshot, Throwable error) {
        if (stale(slot, generation)) {
            return;
        }
        if (error == null) {
            ready(slot, Set.copyOf(snapshot));
            return;
        }
        var rejection = subscriptionRejection(error);
        if (rejection == KiwoomWebSocketClient.SubscriptionRejection.NONE) {
            return;
        }
        if (rejection == KiwoomWebSocketClient.SubscriptionRejection.LIMIT_EXCEEDED) {
            log.warn("회원 {} 키움 실시간 종목 수 한도 거절, 현재 종목 {}개", slot.memberId(), snapshot.size());
        } else {
            log.warn("회원 {} 키움 종목 재등록 거절, 분류 {}", slot.memberId(), rejection);
        }
        if (rejection == KiwoomWebSocketClient.SubscriptionRejection.RATE_LIMITED) {
            retryLater(slot, generation, () -> registerStocks(slot, generation, snapshot));
        } else {
            // 키움과 승인 상태가 어긋났으므로 연결을 새로 열어 처음부터 다시 등록한다.
            slot.client.close();
        }
    }

    private void ready(Slot slot, Set<String> approved) {
        slot.approved.clear();
        latest.remove(EventAudience.member(slot.memberId()));
        slot.approved.addAll(approved);
        int attempts = slot.policy.attempt();
        slot.policy.recovered();
        boolean recovered = slot.state == State.RECOVERING;
        slot.state = State.READY;
        announce(slot, RealtimeStatusChanged.Status.READY);
        if (recovered) {
            log.info("회원 {} 키움 실시간 연결 복구 완료, 시도 {}회, 재등록 종목 {}개",
                    slot.memberId(), attempts, approved.size());
        }
        process(slot);
    }

    /** 앱키 전송 허가를 받은 뒤, 세대와 회원 키가 그대로일 때만 보낸다. */
    private void paced(Slot slot, long generation, RealtimeCommandPacer.Command command, Runnable send) {
        var permit = pacer.acquire(slot.credential.appKey(), command);
        slot.permits.add(permit);
        permit.granted().whenComplete((ignored, error) -> {
            if (error == null) {
                submit(() -> {
                    slot.permits.remove(permit);
                    if (stale(slot, generation)) {
                        return;
                    }
                    if (!current(slot.credential)) {
                        close(slot, true, "CREDENTIAL_CHANGED");
                        return;
                    }
                    send.run();
                });
            }
        });
    }

    private void retryLater(Slot slot, long generation, Runnable retry) {
        slot.scheduled = worker.schedule(() -> {
            if (!stale(slot, generation)) {
                retry.run();
            }
        }, RATE_LIMIT_RETRY, TimeUnit.NANOSECONDS);
    }

    private void disconnected(MemberStream stream, SseConnectionRegistry.End reason) {
        long memberId = stream.owner().memberId();
        Slot slot = members.get(memberId);
        if (slot == null || slot.stream != stream || slot.closing) {
            return;
        }
        if (reason == SseConnectionRegistry.End.SHUTDOWN) {
            close(slot, true, "SHUTDOWN");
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
            close(slot, false, "GRACE_EXPIRED");
        } else {
            scheduleExpiry(slot, detached);
        }
    }

    @Override
    public CompletionStage<Void> change(Owner owner, String stockCode, boolean subscribed, RequestLifetime lifetime) {
        return change(owner, stockCode, subscribed, lifetime, false);
    }

    @Override
    public CompletionStage<Void> changeDetail(Owner owner, String stockCode, boolean subscribed) {
        return change(owner, stockCode, subscribed, new RequestLifetime(), true);
    }

    private CompletionStage<Void> change(Owner owner, String stockCode, boolean subscribed, RequestLifetime lifetime,
            boolean detail) {
        var result = new CompletableFuture<Void>();
        var stream = registry.currentMemberStream(owner.memberId());
        if (stream == null || !stream.owner().equals(owner)) {
            reject(result);
            return result;
        }
        if (!submit(() -> enqueue(owner.memberId(), new Command(stream, stockCode, subscribed, detail, lifetime, result)))) {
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
            } else if (command.waiting) {
                return;
            } else if (!command.started && command.lifetime.isExpired()) {
                command.result.cancel(false);
                slot.commands.remove();
            } else if (slot.desired.contains(command.code) == command.upstreamSubscribe(slot)) {
                if (command.started || command.lifetime.tryStart()) {
                    command.updateOwner(slot);
                    command.result.complete(null);
                } else {
                    command.result.cancel(false);
                }
                slot.commands.remove();
            } else if (exceedsStockLimit(slot, command)) {
                if (command.started || command.lifetime.tryStart()) {
                    command.result.completeExceptionally(
                            new BusinessException(ErrorCode.REALTIME_SUBSCRIPTION_LIMIT_EXCEEDED));
                } else {
                    command.result.cancel(false);
                }
                slot.commands.remove();
            } else {
                // 허가를 기다리는 동안에는 요청을 시작하지 않아 HTTP 만료로 버릴 수 있게 한다.
                command.waiting = true;
                long generation = slot.generation;
                paced(slot, generation, command.upstreamSubscribe(slot) ? RealtimeCommandPacer.Command.REG
                        : RealtimeCommandPacer.Command.REMOVE, () -> send(slot, command, generation));
                return;
            }
        }
    }

    /**
     * 키움은 연결 전체 종목 수를 넘는 등록 묶음을 통째로 거절하므로 보내기 전에 막는다.
     * 앞선 명령의 응답을 받은 뒤에 판정하므로 먼저 들어온 해제 결과가 반영돼 있다.
     */
    private boolean exceedsStockLimit(Slot slot, Command command) {
        return command.upstreamSubscribe(slot) && slot.approved.size() >= maxStocks;
    }

    private void send(Slot slot, Command command, long generation) {
        if (slot.commands.peek() != command) {
            return;
        }
        if (!eligible(slot, command.stream)) {
            reject(command.result);
            slot.commands.remove();
            process(slot);
            return;
        }
        if (!command.started && !command.lifetime.tryStart()) {
            command.result.cancel(false);
            slot.commands.remove();
            process(slot);
            return;
        }
        command.started = true;
        List<String> codes = List.of(command.code);
        CompletionStage<Void> sent = command.upstreamSubscribe(slot)
                ? slot.client.register(GROUP, "1", codes, STOCK_TYPES) : slot.client.remove(GROUP, codes, STOCK_TYPES);
        sent.whenComplete((value, error) -> submit(() -> complete(slot, command, generation, error)));
    }

    private void complete(Slot slot, Command command, long generation, Throwable error) {
        if (slot.closing || slot.commands.peek() != command) {
            return;
        }
        if (error == null && generation == slot.generation) {
            // 끊기기 전에 받은 성공 응답만 원하는 목록과 승인 목록에 반영한다.
            boolean upstreamSubscribe = command.upstreamSubscribe(slot);
            command.updateOwner(slot);
            if (upstreamSubscribe) {
                slot.desired.add(command.code);
                slot.approved.add(command.code);
            } else {
                slot.desired.remove(command.code);
                slot.approved.remove(command.code);
                var quotes = latest.get(EventAudience.member(slot.memberId()));
                if (quotes != null) {
                    quotes.remove(command.code);
                }
            }
            slot.commands.remove();
            if (eligible(slot, command.stream)) {
                command.result.complete(null);
            } else {
                reject(command.result);
            }
            process(slot);
            return;
        }
        var rejection = subscriptionRejection(error);
        if (rejection == KiwoomWebSocketClient.SubscriptionRejection.RATE_LIMITED && generation == slot.generation) {
            retryLater(slot, generation, () -> {
                if (slot.commands.peek() == command) {
                    command.waiting = false;
                    process(slot);
                }
            });
            return;
        }
        slot.commands.remove();
        if (rejection == KiwoomWebSocketClient.SubscriptionRejection.NONE || generation != slot.generation) {
            // 연결이 끊겨 응답을 받지 못한 요청은 502가 아니라 409로 끝낸다.
            reject(command.result);
        } else {
            command.result.completeExceptionally(new BusinessException(ErrorCode.KIWOOM_UPSTREAM_ERROR));
        }
        process(slot);
    }

    private boolean eligible(Slot slot, MemberStream stream) {
        return slot.state == State.READY && isCurrent(slot, stream) && slot.client.isAuthenticated();
    }

    private boolean isCurrent(Slot slot, MemberStream stream) {
        return !slot.closing && slot.stream == stream
                && registry.currentMemberStream(stream.owner().memberId()) == stream;
    }

    private void receive(Slot slot, long generation, MemberStream target, JsonNode message, Instant receivedAt,
            int approvedAccounts) {
        if (stale(slot, generation) || members.get(slot.memberId()) != slot) {
            return;
        }
        boolean deliver = target != null && isCurrent(slot, target);
        // 화면 재접속 유예 중에는 승인된 종목 시세만 갱신하고 다른 화면으로 전달하지 않는다.
        Long closedAt = slot.stream.closedAt();
        if (!deliver && (target != null && !target.owner().equals(slot.stream.owner())
                || closedAt != null && registry.now() - closedAt >= GRACE)) {
            return;
        }
        var audience = EventAudience.member(slot.memberId());
        for (var event : adapter.convert(message, audience, receivedAt).events()) {
            boolean approved = switch (event.type()) {
                case ORDER_UPDATE -> approvedAccounts >= 1;
                case HOLDING_UPDATE -> approvedAccounts == 2;
                case STOCK_TRADE -> slot.state == State.READY
                        && slot.approved.contains(((StockTradeReceived) event.data()).subscriptionCode());
                case REALTIME_STATUS -> false;
            };
            if (approved) {
                if (event.data() instanceof StockTradeReceived trade) {
                    var quotes = latest.computeIfAbsent(audience, ignored -> new ConcurrentHashMap<>());
                    var previous = quotes.get(trade.subscriptionCode());
                    if (previous != null && previous.receivedAt().isAfter(receivedAt)) {
                        continue;
                    }
                    quotes.put(trade.subscriptionCode(), event);
                }
                if (deliver) {
                    boolean legacy = !(event.data() instanceof StockTradeReceived trade)
                            || slot.explicitSubscriptions.contains(trade.subscriptionCode());
                    publisher.publishToMember(event, target.id(), legacy);
                }
            }
        }
    }

    private void finished(Slot slot, long generation) {
        if (generation != slot.generation) {
            return;
        }
        slot.live = false;
        if (slot.closing) {
            remove(slot);
            return;
        }
        cancelPending(slot);
        slot.approved.clear();
        latest.remove(EventAudience.member(slot.memberId()));
        slot.commands.forEach(this::rejectUnlessExpired);
        slot.commands.clear();
        if (slot.state == State.CONNECTING) {
            // 최초 연결 실패는 #46 규칙대로 회원 SSE를 닫는다.
            closeUnavailable(slot, "FIRST_CONNECTION_FAILED");
            return;
        }
        String cause = classify(slot.lastFailure);
        if (slot.state == State.READY) {
            slot.state = State.RECOVERING;
            announce(slot, RealtimeStatusChanged.Status.RECOVERING);
            log.warn("회원 {} 키움 실시간 연결 끊김, 원인 {}", slot.memberId(), cause);
        }
        var decision = slot.policy.onFailure(slot.lastFailure == null
                ? new IllegalStateException("Connection ended") : slot.lastFailure);
        switch (decision.action()) {
            case GIVE_UP -> closeUnavailable(slot, cause);
            case RETRY_WITH_NEW_TOKEN -> {
                clients.invalidate(slot.credential, decision.rejectedToken());
                scheduleReconnect(slot, decision.delay());
            }
            case RETRY -> scheduleReconnect(slot, decision.delay());
        }
    }

    private void scheduleReconnect(Slot slot, Duration delay) {
        log.info("회원 {} 키움 실시간 재연결 예약, 시도 {}회, 대기 {}ms",
                slot.memberId(), slot.policy.attempt(), delay.toMillis());
        long generation = slot.generation;
        slot.scheduled = worker.schedule(() -> reconnect(slot, generation), delay.toNanos(), TimeUnit.NANOSECONDS);
    }

    private void reconnect(Slot slot, long generation) {
        if (slot.closing || generation != slot.generation || stopping) {
            return;
        }
        // 복구 중 키가 바뀌거나 지워졌으면 이전 키로 LOGIN하지 않는다.
        var credential = usableCredential(slot.memberId(), slot.credential);
        if (credential == null || !current(slot.credential)) {
            close(slot, true, "CREDENTIAL_CHANGED");
            return;
        }
        slot.credential = credential;
        connect(slot);
    }

    private void announce(Slot slot, RealtimeStatusChanged.Status next) {
        if (slot.announced == next) {
            return;
        }
        slot.announced = next;
        publisher.publishToMember(status(slot, next), slot.stream.id());
    }

    private static RealtimeEvent status(Slot slot, RealtimeStatusChanged.Status status) {
        return RealtimeEvent.of(EventAudience.member(slot.memberId()), Instant.now(), new RealtimeStatusChanged(status));
    }

    private boolean stale(Slot slot, long generation) {
        return slot.closing || generation != slot.generation || !slot.live;
    }

    private void closeUnavailable(Slot slot, String reason) {
        if (!slot.closing) {
            close(slot, false, reason);
            publisher.closeUnavailableMemberStream(slot.stream);
        }
    }

    private void close(Slot slot, boolean closeStream, String reason) {
        if (slot.closing) {
            return;
        }
        slot.closing = true;
        if (slot.state != State.CONNECTING && !"LOGOUT".equals(reason) && !"GRACE_EXPIRED".equals(reason)
                && !"REPLACED".equals(reason) && !"SHUTDOWN".equals(reason)) {
            log.warn("회원 {} 키움 실시간 재연결 중단, 원인 {}", slot.memberId(), reason);
        }
        cancelExpiry(slot);
        cancelPending(slot);
        slot.approved.clear();
        latest.remove(EventAudience.member(slot.memberId()));
        slot.commands.forEach(this::rejectUnlessExpired);
        slot.commands.clear();
        if (closeStream) {
            registry.closeMemberStream(slot.stream);
        }
        if (slot.live) {
            slot.client.close();
        } else {
            remove(slot);
        }
    }

    private void remove(Slot slot) {
        members.remove(slot.memberId(), slot);
        if (slot.replacement != null) {
            var replacement = slot.replacement;
            slot.replacement = null;
            attach(replacement);
        }
    }

    private void cancelPending(Slot slot) {
        if (slot.scheduled != null) {
            slot.scheduled.cancel(false);
            slot.scheduled = null;
        }
        slot.permits.forEach(RealtimeCommandPacer.Permit::cancel);
        slot.permits.clear();
    }

    private void cancelExpiry(Slot slot) {
        if (slot.expiry != null) {
            slot.expiry.cancel(false);
            slot.expiry = null;
        }
    }

    private static KiwoomWebSocketClient.SubscriptionRejection subscriptionRejection(Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        return cause instanceof KiwoomWebSocketClient.Failure failure
                ? failure.subscriptionRejection() : KiwoomWebSocketClient.SubscriptionRejection.NONE;
    }

    // 로그에는 키·토큰·키움 원문 대신 분류 이름만 남긴다.
    private static String classify(Throwable error) {
        Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
        if (cause instanceof KiwoomWebSocketClient.Failure failure) {
            if (failure.tokenFailure() != KiwoomWebSocketClient.TokenFailure.NONE) {
                return "TOKEN_" + failure.tokenFailure();
            }
            if (failure.loginRejection() != KiwoomWebSocketClient.LoginRejection.NONE) {
                return "LOGIN_" + failure.loginRejection();
            }
        }
        return cause == null ? "CLOSED" : "TRANSIENT";
    }

    // 이미 HTTP에서 만료로 끝난 요청은 결과를 바꾸지 않는다(FR-012a).
    private void rejectUnlessExpired(Command command) {
        if (!command.discardIfExpired()) {
            reject(command.result);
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

    RealtimeEvent latest(EventAudience audience, String code) {
        return latest.getOrDefault(audience, Map.of()).get(code);
    }

    State state(long memberId) {
        var slot = members.get(memberId);
        return slot == null || slot.closing ? null : slot.state;
    }

    @PreDestroy
    void stop() {
        submit(() -> {
            stopping = true;
            List.copyOf(members.values()).forEach(slot -> close(slot, true, "SHUTDOWN"));
        });
        if (ownsWorker) {
            worker.shutdown();
        }
    }

    private static final class Slot {
        private MemberStream stream;
        private MemberStream replacement;
        private KiwoomCredential credential;
        private KiwoomWebSocketClient client;
        private final RealtimeReconnectPolicy policy;
        private final Set<String> desired = new HashSet<>();
        private final Set<String> detailSubscriptions = new HashSet<>();
        private final Set<String> explicitSubscriptions = new HashSet<>();
        private final Set<String> approved = new HashSet<>();
        private final ArrayDeque<Command> commands = new ArrayDeque<>();
        private final Set<RealtimeCommandPacer.Permit> permits = new HashSet<>();
        private State state = State.CONNECTING;
        // 최초 준비는 알리지 않으므로 READY에서 시작한다.
        private RealtimeStatusChanged.Status announced = RealtimeStatusChanged.Status.READY;
        private long generation;
        private boolean live;
        private Throwable lastFailure;
        private ScheduledFuture<?> expiry;
        private ScheduledFuture<?> scheduled;
        private CompletableFuture<Void> orderRegistration;
        private CompletableFuture<Void> holdingRegistration;
        private long registrationGeneration;
        private boolean closing;

        private Slot(MemberStream stream, KiwoomCredential credential, RealtimeReconnectPolicy policy) {
            this.stream = stream;
            this.credential = credential;
            this.policy = policy;
        }

        private long memberId() {
            return stream.owner().memberId();
        }

        private synchronized void resetConnection() {
            orderRegistration = null;
            holdingRegistration = null;
            registrationGeneration = generation;
            approved.clear();
            lastFailure = null;
        }

        private synchronized int approvedAccountTypes(long connection) {
            if (connection != registrationGeneration) {
                return 0;
            }
            if (approved(holdingRegistration)) {
                return 2;
            }
            return approved(orderRegistration) ? 1 : 0;
        }

        private static boolean approved(CompletableFuture<Void> registration) {
            return registration != null && registration.isDone() && !registration.isCompletedExceptionally();
        }
    }

    private static final class Command {
        private final MemberStream stream;
        private final String code;
        private final boolean subscribe;
        private final boolean detail;
        private final RequestLifetime lifetime;
        private final CompletableFuture<Void> result;
        private boolean waiting;
        private boolean started;

        private Command(MemberStream stream, String code, boolean subscribe, boolean detail, RequestLifetime lifetime,
                CompletableFuture<Void> result) {
            this.stream = stream;
            this.code = code;
            this.subscribe = subscribe;
            this.detail = detail;
            this.lifetime = lifetime;
            this.result = result;
        }

        private boolean upstreamSubscribe(Slot slot) {
            return subscribe || (detail ? slot.explicitSubscriptions : slot.detailSubscriptions).contains(code);
        }

        private void updateOwner(Slot slot) {
            var owned = detail ? slot.detailSubscriptions : slot.explicitSubscriptions;
            if (subscribe) {
                owned.add(code);
            } else {
                owned.remove(code);
            }
        }

        private boolean discardIfExpired() {
            if (started || !lifetime.isExpired()) {
                return false;
            }
            result.cancel(false);
            return true;
        }
    }
}
