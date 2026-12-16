package com.trade101.infra.kiwoom.websocket;

import com.trade101.domain.stock.gateway.PopularSymbols;
import com.trade101.domain.stock.gateway.RealtimeStatusChanged;
import com.trade101.domain.stock.gateway.RealtimeStockCode;
import com.trade101.domain.stock.gateway.StockTradeReceived;
import com.trade101.domain.stock.gateway.StockChartCollectionEvents;
import com.trade101.global.event.EventAudience;
import com.trade101.global.event.RealtimeEvent;
import com.trade101.global.sse.SseConnectionRegistry;
import com.trade101.global.sse.SseEventPublisher;
import com.trade101.infra.kiwoom.adapter.KiwoomRealtimeAdapter;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import com.trade101.domain.stock.service.MarketSessionService;
import org.springframework.core.env.Environment;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.DoubleSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 서비스 앱키로 설정 종목 시세를 받는 공용 연결. 끊기면 백오프 뒤 다시 연결해 설정 종목 전체를 재등록한다.
 * 상태는 작업자 스레드 하나에서만 바꾸고, 이전 연결(세대)의 늦은 콜백은 무시한다.
 */
@Component
class PublicRealtimeConnection {
    enum State { IDLE, CONNECTING, READY, RECOVERING, GAVE_UP, STOPPED }

    private static final Logger log = LoggerFactory.getLogger(PublicRealtimeConnection.class);
    private static final String GROUP = "1";
    private static final List<String> TYPES = List.of("0B");
    // 105110은 앱키 기준 1초 창이 비워져야 풀리므로 1초보다 조금 더 기다린다.
    private static final Duration RATE_LIMIT_RETRY = Duration.ofMillis(1_100);

    private final KiwoomCredentialProvider credentials;
    private final KiwoomRealtimeClientFactory clients;
    private final SseEventPublisher publisher;
    private final RealtimeCommandPacer pacer;
    private final Map<String, RealtimeEvent> latest = new ConcurrentHashMap<>();
    private boolean followRanking;
    private Set<String> desired = Set.of();
    private Set<String> accepted = Set.of();
    private boolean homeEnabled;

    private MarketSessionService market;
    private String lastSession;
    private boolean marketPending;
    private boolean marketRegistered;

    @Autowired(required = false)
    private PublicTradeObserver observer;

    @Autowired
    private ApplicationEventPublisher collectionEvents;
    private UUID collectionEpoch = UUID.randomUUID();

    private void publishCollectionState() {
        if (collectionEvents != null) {
            collectionEvents.publishEvent(new StockChartCollectionEvents.Subscription(
                    collectionEpoch, symbols, accepted, Instant.now()));
        }
    }

    @Autowired(required = false)
    void enableHome(Environment environment, MarketSessionService market) {
        configureHome(environment, market);
        worker.scheduleWithFixedDelay(() -> sendMarket(null), 1, 1, TimeUnit.SECONDS);
    }

    void configureHome(Environment environment, MarketSessionService market) {
        this.market = market;
        homeEnabled = true;
        configureHome(environment);
    }

    void configureHome(Environment environment) {
        if (!KiwoomProperties.allowsManualSymbols(environment)) {
            followRanking = true;
            symbols = Set.of();
        }
        desired = symbols;
    }

    private void sendMarket(UUID target) {
        var now = Instant.now();
        String value = market.status(now);
        if (target == null && value.equals(lastSession)) {
            return;
        }
        if (target == null) {
            lastSession = value;
        }
        publisher.publicState("market-status", Map.of("session", "KRX_REGULAR",
                "status", value, "asOf", now.toString()), target);
    }

    private void sendStatus(UUID target) {
        String value = switch (state) {
            case READY -> "READY";
            case GAVE_UP, STOPPED -> "UNAVAILABLE";
            case RECOVERING -> "RECOVERING";
            case IDLE -> "IDLE";
            case CONNECTING -> "CONNECTING";
        };
        publisher.publicState("realtime-status", Map.of("status", value), target);
    }

    List<String> delayed() {
        return desired.stream().filter(code -> !accepted.contains(code)).sorted().toList();
    }

    private void reportDelay() {
        if (homeEnabled) {
            publisher.publicState("subscription-delay", Map.of("stockCodes", delayed()), null);
        }
    }
    private final int limit;
    private Set<String> symbols;
    private Set<String> requestedSymbols = Set.of();
    private boolean replacing;
    private final KiwoomRealtimeAdapter adapter = new KiwoomRealtimeAdapter();
    private final ScheduledExecutorService worker;
    private final boolean ownsWorker;
    private final RealtimeReconnectPolicy policy;

    private State state = State.IDLE;
    private long generation;
    private KiwoomWebSocketClient client;
    private KiwoomCredential credential;
    private Throwable lastFailure;
    private boolean approved;
    // 최초 준비는 알리지 않으므로 READY에서 시작한다.
    private RealtimeStatusChanged.Status announced = RealtimeStatusChanged.Status.READY;
    private ScheduledFuture<?> scheduled;
    private RealtimeCommandPacer.Permit permit;

    @Autowired
    PublicRealtimeConnection(KiwoomCredentialProvider credentials, KiwoomRealtimeClientFactory clients,
            SseEventPublisher publisher, KiwoomProperties properties, RealtimeCommandPacer pacer) {
        this(credentials, clients, publisher, properties, pacer, Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "kiwoom-public-realtime");
            thread.setDaemon(true);
            return thread;
        }), new RealtimeReconnectPolicy(), true);
    }

    PublicRealtimeConnection(KiwoomCredentialProvider credentials, KiwoomRealtimeClientFactory clients,
            SseEventPublisher publisher, KiwoomProperties properties, RealtimeCommandPacer pacer,
            ScheduledExecutorService worker, DoubleSupplier random) {
        this(credentials, clients, publisher, properties, pacer, worker, new RealtimeReconnectPolicy(random), false);
    }

    private PublicRealtimeConnection(KiwoomCredentialProvider credentials, KiwoomRealtimeClientFactory clients,
            SseEventPublisher publisher, KiwoomProperties properties, RealtimeCommandPacer pacer,
            ScheduledExecutorService worker, RealtimeReconnectPolicy policy, boolean ownsWorker) {
        this.credentials = credentials;
        this.clients = clients;
        this.publisher = publisher;
        this.pacer = pacer;
        this.symbols = Set.copyOf(properties.getRealtimePublicSymbols());
        this.followRanking = symbols.isEmpty();
        this.limit = properties.getRealtime().getMaxStocksPerConnection();
        this.worker = worker;
        this.policy = policy;
        this.ownsWorker = ownsWorker;
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        submit(() -> {
            if (symbols.isEmpty() || state != State.IDLE) {
                return;
            }
            state = State.CONNECTING;
            connect();
        });
    }

    @EventListener
    void rankingChanged(PopularSymbols ranking) {
        if (!followRanking) {
            return;
        }
        var all = Set.copyOf(ranking.codes());
        var next = Set.copyOf(ranking.codes().stream().filter(RealtimeStockCode::valid).distinct().limit(limit).toList());
        submit(() -> {
            if (state == State.STOPPED || desired.equals(all) && symbols.equals(next)) {
                return;
            }
            desired = all;
            if (symbols.equals(next)) {
                reportDelay();
                return;
            }
            symbols = next;
            latest.keySet().retainAll(next);
            publisher.retainPublicSymbols(next);
            accepted = accepted.stream().filter(next::contains).collect(java.util.stream.Collectors.toUnmodifiableSet());
            publishCollectionState();
            reportDelay();
            if (next.isEmpty()) {
                generation++;
                cancelPending();
                state = State.IDLE;
                if (homeEnabled) {
                    market.reset();
                    sendMarket(null);
                    announced = null;
                    sendStatus(null);
                }
                if (client != null) {
                    client.close();
                }
            } else if (state == State.IDLE) {
                state = State.CONNECTING;
                if (homeEnabled) {
                    sendStatus(null);
                }
                connect();
            } else if (state == State.READY && !replacing && !marketPending) {
                replacing = true;
                requestRegistration(generation);
            }
        });
    }

    @EventListener
    void streamOpened(SseConnectionRegistry.Opened opened) {
        if (opened.audience().scope() != EventAudience.Scope.SERVICE) {
            return;
        }
        submit(() -> {
            publisher.beginPublicSnapshot(opened.id());
            latest.values().forEach(event -> publisher.publishToConnection(event, opened.id()));
            if (homeEnabled) {
                sendMarket(opened.id());
                sendStatus(opened.id());
            } else if (announced == RealtimeStatusChanged.Status.RECOVERING) {
                publisher.publishToConnection(status(RealtimeStatusChanged.Status.RECOVERING), opened.id());
            }
            if (homeEnabled) {
                publisher.publicState("subscription-delay", Map.of("stockCodes", delayed()), opened.id());
            }
            publisher.finishPublicSnapshot(opened.id());
        });
    }

    RealtimeEvent latest(String code) {
        return latest.get(code);
    }

    State state() {
        return state;
    }

    private void connect() {
        long current = ++generation;
        collectionEpoch = UUID.randomUUID();
        approved = false;
        replacing = false;
        marketPending = false;
        marketRegistered = false;
        lastFailure = null;
        try {
            credential = credentials.getServiceCredential();
            client = clients.create(credential, new KiwoomWebSocketClient.Events() {
                @Override
                public void real(JsonNode message) {
                    Instant receivedAt = Instant.now();
                    if (observer != null) {
                        for (JsonNode item : message.path("data")) {
                            if ("0B".equals(item.path("type").asText())) {
                                observer.received(item.path("item").asText(), item.at("/values/10").asText(), receivedAt);
                            }
                        }
                    }
                    submit(() -> receive(current, message, receivedAt));
                }
            });
        } catch (RuntimeException unavailable) {
            client = null;
            lastFailure = unavailable;
            terminated(current);
            return;
        }
        var connecting = client;
        connecting.authentication().whenComplete((ignored, error) -> submit(() -> {
            if (error == null) {
                authenticated(current);
            } else if (current == generation) {
                lastFailure = error;
            }
        }));
        connecting.termination().whenComplete((ignored, error) -> submit(() -> terminated(current)));
        connecting.connect();
    }

    private void authenticated(long current) {
        if (stale(current)) {
            return;
        }
        policy.authenticated();
        requestRegistration(current);
    }

    private void requestRegistration(long current) {
        var requested = pacer.acquire(credential.appKey(), RealtimeCommandPacer.Command.REG);
        permit = requested;
        requested.granted().whenComplete((ignored, error) -> {
            if (error == null) {
                submit(() -> {
                    if (permit == requested) {
                        permit = null;
                    }
                    sendRegistration(current);
                });
            }
        });
    }

    private void sendRegistration(long current) {
        if (stale(current)) {
            return;
        }
        requestedSymbols = symbols;
        client.register(GROUP, replacing ? "0" : "1", List.copyOf(requestedSymbols), TYPES)
                .whenComplete((ignored, error) -> submit(() -> registered(current, error)));
    }

    // 종목 그룹 교체와 장운영 등록은 같은 연결의 명령 응답을 기다린 뒤 직렬로 보낸다.
    private void registerMarket(long current) {
        marketPending = true;
        var requested = pacer.acquire(credential.appKey(), RealtimeCommandPacer.Command.REG);
        permit = requested;
        requested.granted().whenComplete((ignored, error) -> submit(() -> {
            if (stale(current) || permit != requested || error != null) {
                return;
            }
            permit = null;
            client.register("2", "1", List.of(""), List.of("0s")).whenComplete((result, failure) -> submit(() -> {
                if (stale(current)) {
                    return;
                }
                marketPending = false;
                marketRegistered = failure == null;
                if (!marketRegistered) {
                    log.warn("공용 장운영 등록 거절, 거래일 일정으로 판정");
                }
                if (!symbols.equals(accepted)) {
                    replacing = true;
                    requestRegistration(current);
                }
            }));
        }));
    }

    private void registered(long current, Throwable error) {
        if (stale(current)) {
            return;
        }
        if (error == null) {
            if (!requestedSymbols.equals(symbols)) {
                replacing = true;
                requestRegistration(current);
                return;
            }
            replacing = false;
            accepted = requestedSymbols;
            reportDelay();
            approved = true;
            int attempts = policy.attempt();
            policy.recovered();
            boolean recovered = state == State.RECOVERING;
            boolean initial = state != State.READY;
            state = State.READY;
            publishCollectionState();
            if (homeEnabled && initial) {
                sendStatus(null);
                announced = RealtimeStatusChanged.Status.READY;
                registerMarket(current);
            } else {
                announce(RealtimeStatusChanged.Status.READY);
            }
            if (recovered) {
                log.info("공용 키움 실시간 연결 복구 완료, 시도 {}회, 재등록 종목 {}개", attempts, symbols.size());
            } else {
                log.info("공용 키움 실시간 연결 준비, 활성 연결 1개");
            }
            return;
        }
        var rejection = subscriptionRejection(error);
        if (rejection == KiwoomWebSocketClient.SubscriptionRejection.LIMIT_EXCEEDED) {
            log.warn("공용 키움 실시간 종목 수 한도 거절, 현재 종목 {}개", symbols.size());
        } else {
            log.warn("공용 키움 실시간 등록 거절, 분류 {}", rejection);
        }
        if (rejection == KiwoomWebSocketClient.SubscriptionRejection.RATE_LIMITED) {
            scheduled = worker.schedule(() -> {
                if (!stale(current)) {
                    requestRegistration(current);
                }
            }, RATE_LIMIT_RETRY.toNanos(), TimeUnit.NANOSECONDS);
            return;
        }
        // 키움과 승인 상태가 어긋났으므로 연결을 새로 열어 처음부터 다시 등록한다.
        client.close();
    }

    private void receive(long current, JsonNode message, Instant receivedAt) {
        if (current != generation || state != State.READY || !approved) {
            return;
        }
        if (marketRegistered) {
            for (String code : adapter.marketSignals(message)) {
                market.signal(code, receivedAt);
                sendMarket(null);
            }
        }
        for (var event : adapter.convert(message, EventAudience.service(), receivedAt).events()) {
            if (event.data() instanceof StockTradeReceived trade && symbols.contains(trade.subscriptionCode())
                    && accepted.contains(trade.subscriptionCode())) {
                var previous = latest.get(trade.subscriptionCode());
                if (previous != null && previous.receivedAt().isAfter(receivedAt)) {
                    continue;
                }
                if (collectionEvents != null) {
                    collectionEvents.publishEvent(new StockChartCollectionEvents.Trade(collectionEpoch, trade, receivedAt));
                }
                latest.put(trade.subscriptionCode(), event);
                publisher.publishLive(event);
            }
        }
    }

    private void terminated(long current) {
        if (current != generation || state == State.STOPPED || state == State.GAVE_UP) {
            return;
        }
        cancelPending();
        approved = false;
        accepted = Set.of();
        publishCollectionState();
        if (homeEnabled) {
            market.reset();
            sendMarket(null);
        }
        reportDelay();
        String cause = classify(lastFailure);
        if (state == State.READY || (homeEnabled && state == State.CONNECTING)) {
            state = State.RECOVERING;
            announce(RealtimeStatusChanged.Status.RECOVERING);
            log.warn("공용 키움 실시간 연결 끊김, 원인 {}", cause);
        }
        var decision = policy.onFailure(lastFailure == null
                ? new IllegalStateException("Connection ended") : lastFailure);
        switch (decision.action()) {
            case GIVE_UP -> {
                state = State.GAVE_UP;
                if (homeEnabled) {
                    sendStatus(null);
                }
                log.error("공용 키움 실시간 재연결 중단, 원인 {}", cause);
            }
            case RETRY_WITH_NEW_TOKEN -> {
                clients.invalidate(credential, decision.rejectedToken());
                scheduleReconnect(decision.delay());
            }
            case RETRY -> scheduleReconnect(decision.delay());
        }
    }

    private void scheduleReconnect(Duration delay) {
        log.info("공용 키움 실시간 재연결 예약, 시도 {}회, 대기 {}ms", policy.attempt(), delay.toMillis());
        long current = generation;
        scheduled = worker.schedule(() -> {
            if (current == generation && state != State.STOPPED && state != State.GAVE_UP) {
                connect();
            }
        }, delay.toNanos(), TimeUnit.NANOSECONDS);
    }

    private void announce(RealtimeStatusChanged.Status next) {
        if (announced == next) {
            return;
        }
        announced = next;
        publisher.publishLive(status(next));
    }

    private static RealtimeEvent status(RealtimeStatusChanged.Status status) {
        return RealtimeEvent.of(EventAudience.service(), Instant.now(), new RealtimeStatusChanged(status));
    }

    private boolean stale(long current) {
        return current != generation || client == null || state == State.STOPPED || state == State.GAVE_UP;
    }

    private void cancelPending() {
        if (scheduled != null) {
            scheduled.cancel(false);
            scheduled = null;
        }
        if (permit != null) {
            permit.cancel();
            permit = null;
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

    private void submit(Runnable task) {
        try {
            worker.execute(task);
        } catch (RejectedExecutionException ignored) {
            // 애플리케이션 종료 뒤 도착한 콜백이다.
        }
    }

    @PreDestroy
    void stop() {
        submit(() -> {
            state = State.STOPPED;
            cancelPending();
            approved = false;
            if (client != null) {
                client.close();
            }
        });
        if (ownsWorker) {
            worker.shutdown();
        }
    }
}
