package com.trade101.domain.stock.service;

import com.trade101.global.observability.StockChartTrace;

import com.trade101.domain.member.repository.MemberKiwoomConnectionRepository;
import com.trade101.domain.member.repository.MemberRepository;
import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.member.service.MemberSseSessionIdentity.ConnectionFrame;
import com.trade101.domain.stock.dto.StockDetailSelectionRequest;
import com.trade101.domain.stock.gateway.RealtimeStatusChanged;
import com.trade101.domain.stock.gateway.RealtimeSubscriptionGateway;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.sse.SseConnectionRegistry;
import com.trade101.global.sse.SseEventPublisher;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

@Service
public class StockDetailSelectionService {
    private final Map<Long, Selection> active = new ConcurrentHashMap<>();
    private final Map<Long, String> subscribed = new ConcurrentHashMap<>();
    private final MemberSessionService sessions;
    private final MemberRepository members;
    private final MemberKiwoomConnectionRepository credentials;
    private final SseConnectionRegistry registry;
    private final RealtimeSubscriptionGateway subscriptions;
    private final ApplicationEventPublisher events;
    private final SseEventPublisher publisher;
    private final StockDetailMetrics metrics;
    private final Clock clock;
    private final Map<Long, Long> detached = new ConcurrentHashMap<>();

    public StockDetailSelectionService(MemberSessionService sessions, MemberRepository members,
            MemberKiwoomConnectionRepository credentials, SseConnectionRegistry registry,
            RealtimeSubscriptionGateway subscriptions, ApplicationEventPublisher events, SseEventPublisher publisher,
            StockDetailMetrics metrics, Clock clock) {
        this.sessions = sessions;
        this.members = members;
        this.credentials = credentials;
        this.registry = registry;
        this.subscriptions = subscriptions;
        this.events = events;
        this.publisher = publisher;
        this.metrics = metrics;
        this.clock = clock;
    }

    public synchronized CompletableFuture<Void> select(Identity identity, StockDetailSelectionRequest request) {
        long startedAt = System.nanoTime();
        sessions.requireCurrent(identity);
        if (!request.valid(LocalDate.now(clock.withZone(KrxTradingCalendar.KST)))) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        long memberId = identity.memberId();
        var stream = registry.currentMemberStream(memberId);
        if (stream == null || !stream.id().equals(request.streamEpoch()) || !stream.owner().loginId().equals(identity.sessionId())) {
            throw new BusinessException(ErrorCode.STOCK_DETAIL_STREAM_STALE);
        }
        long connection = members.connectionVersion(memberId).orElseThrow(() -> new BusinessException(ErrorCode.AUTH_REQUIRED));
        if (!credentials.existsById(memberId)) {
            throw new BusinessException(ErrorCode.KIWOOM_CONNECTION_REQUIRED);
        }
        var previous = active.get(memberId);
        if (previous != null && previous.request.streamEpoch().equals(request.streamEpoch())) {
            if (request.selectionVersion() < previous.request.selectionVersion()
                    || (request.selectionVersion() == previous.request.selectionVersion() && !request.equals(previous.request))) {
                throw new BusinessException(ErrorCode.STOCK_DETAIL_SELECTION_CONFLICT);
            }
            if (request.equals(previous.request) && !previous.accepted.isCompletedExceptionally()) {
                return previous.accepted;
            }
        }
        var selection = new Selection(identity, request, connection, startedAt);
        active.put(memberId, selection);
        if (previous != null) {
            previous.invalidated.countDown();
        }
        detached.remove(memberId);
        subscriptions.changeDetail(stream.owner(), request.stockCode(), true).whenComplete((ignored, failure) -> {
            if (failure != null) {
                selection.accepted.completeExceptionally(failure);
            } else {
                accepted(selection, stream.owner());
            }
        });
        return selection.accepted;
    }

    private synchronized void accepted(Selection selection, com.trade101.global.sse.SseMemberIdentity.Owner owner) {
        long memberId = selection.identity.memberId();
        String code = selection.request.stockCode();
        if (active.get(memberId) != selection) {
            var current = active.get(memberId);
            if (current == null || !current.request.stockCode().equals(code)) {
                subscriptions.changeDetail(owner, code, false);
            }
            metrics.count("selection_discarded");
            selection.accepted.completeExceptionally(new BusinessException(ErrorCode.STOCK_DETAIL_SELECTION_CONFLICT));
            return;
        }
        String oldCode = subscribed.put(memberId, code);
        if (oldCode != null && !oldCode.equals(code)) {
            subscriptions.changeDetail(owner, oldCode, false);
        }
        try (var trace = StockChartTrace.open(selection.traceId)) {
            metrics.phase("selection_accept", selection.startedAt);
        }
        selection.accepted.complete(null);
        start(selection);
    }

    synchronized void restart(Sync sync) {
        if (current(sync)) {
            start(sync.selection);
        }
    }

    private void start(Selection selection) {
        long version = ++selection.syncVersion;
        selection.invalidated.countDown();
        selection.invalidated = new CountDownLatch(1);
        var traceId = version == 1L ? selection.traceId : "chart-" + UUID.randomUUID();
        var sync = new Sync(selection, version, System.nanoTime(), traceId, selection.invalidated);
        if (version > 1) {
            metrics.count("resync");
        }
        send(sync, "stock-detail-sync", Map.of());
        events.publishEvent(sync);
    }

    public synchronized void remove(Identity identity, UUID epoch, long version) {
        sessions.requireCurrent(identity);
        var selection = active.get(identity.memberId());
        if (selection == null || !selection.identity.equals(identity)
                || !selection.request.streamEpoch().equals(epoch) || selection.request.selectionVersion() != version) {
            return;
        }
        active.remove(identity.memberId(), selection);
        selection.invalidated.countDown();
        var stream = registry.currentMemberStream(identity.memberId());
        String code = subscribed.remove(identity.memberId());
        if (stream != null && stream.id().equals(epoch) && code != null) {
            subscriptions.changeDetail(stream.owner(), code, false);
        }
    }

    @EventListener
    void authorizationEnded(com.trade101.domain.member.service.MemberSessionService.SessionEnded event) {
        var selection = active.get(event.identity().memberId());
        if (selection != null && selection.identity.equals(event.identity())) {
            active.remove(event.identity().memberId(), selection);
            selection.invalidated.countDown();
        }
    }

    @EventListener
    synchronized void streamClosed(SseConnectionRegistry.Closed event) {
        if (event.memberStream() == null) {
            return;
        }
        long memberId = event.memberStream().owner().memberId();
        var selection = active.get(memberId);
        if (selection != null && selection.request.streamEpoch().equals(event.id())) {
            active.remove(memberId, selection);
            selection.invalidated.countDown();
        }
        if (subscribed.containsKey(memberId) && active.get(memberId) == null) {
            detached.put(memberId, System.nanoTime());
        }
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 10_000)
    synchronized void forgetDetached() {
        long now = System.nanoTime();
        detached.entrySet().removeIf(entry -> {
            long memberId = entry.getKey();
            if (now - entry.getValue() < java.time.Duration.ofSeconds(30).toNanos() || active.containsKey(memberId)) {
                return false;
            }
            subscribed.remove(memberId);
            return true;
        });
    }

    @EventListener
    synchronized void upstream(SseEventPublisher.MemberEvent incoming) {
        if (!(incoming.event().data() instanceof RealtimeStatusChanged status)) {
            return;
        }
        var selection = active.get(incoming.event().audience().memberId());
        if (selection == null || !selection.request.streamEpoch().equals(incoming.streamId())
                || !selection.accepted.isDone() || selection.accepted.isCompletedExceptionally()) {
            return;
        }
        if (status.status() == RealtimeStatusChanged.Status.RECOVERING) {
            selection.syncVersion++;
            selection.invalidated.countDown();
        } else if (status.status() == RealtimeStatusChanged.Status.READY) {
            start(selection);
        }
    }

    void requireHistory(Identity identity, Sync sync, UUID epoch, long selectionVersion) {
        sessions.requireCurrent(identity);
        if (sync == null || !sync.selection.identity.equals(identity) || !sync.request().streamEpoch().equals(epoch)
                || sync.request().selectionVersion() != selectionVersion || !current(sync)) {
            throw new BusinessException(ErrorCode.STOCK_DETAIL_STREAM_STALE);
        }
    }

    boolean selected(Sync sync) {
        return active.get(sync.memberId()) == sync.selection && sync.selection.syncVersion == sync.version;
    }

    public boolean current(Sync sync) {
        var selection = sync.selection;
        long started = System.nanoTime();
        boolean valid = selected(sync)
                && sessions.isCurrentConnection(selection.identity, selection.connectionVersion)
                && selected(sync);
        metrics.phase("membership_check", started);
        return valid;
    }

    public void send(Sync sync, String event, Map<String, ?> fields) {
        send(sync, event, fields, () -> true);
    }

    void sendHistory(Sync sync, List<Map<String, Object>> parts, Map<String, ?> complete, BooleanSupplier valid) {
        if (!selected(sync)) {
            metrics.count("event_discarded");
            return;
        }
        var traceId = eventTraceId(sync, "stock-detail-history-complete");
        try (var trace = StockChartTrace.open(traceId)) {
            publisher.publishHistory(sync.memberId(), sync.request().streamEpoch(),
                    parts.stream().map(fields -> payload(sync, fields, traceId)).toList(),
                    payload(sync, complete, traceId), sendGuard(sync, traceId, valid));
        }
        parts.forEach(part -> metrics.count("stock-detail-history-part"));
        metrics.count("stock-detail-history-complete");
    }

    private BooleanSupplier sendGuard(Sync sync, String traceId, BooleanSupplier valid) {
        var selection = sync.selection;
        return new ConnectionFrame(sessions, selection.identity, selection.connectionVersion, () -> {
            try (var sendTrace = StockChartTrace.open(traceId)) {
                // 이력 유효성 조회 중 다른 종목으로 전환될 수 있다.
                return selected(sync) && valid.getAsBoolean() && selected(sync);
            }
        }, started -> {
            try (var sendTrace = StockChartTrace.open(traceId)) {
                metrics.phase("membership_check", started);
            }
        });
    }

    void send(Sync sync, String event, Map<String, ?> fields, BooleanSupplier valid) {
        if (!selected(sync)) {
            metrics.count("event_discarded");
            return;
        }
        var traceId = eventTraceId(sync, event);
        try (var trace = StockChartTrace.open(traceId)) {
            publisher.publishDetail(sync.memberId(), sync.request().streamEpoch(), event, payload(sync, fields, traceId),
                    sendGuard(sync, traceId, valid));
        }
        metrics.count(event);
        if ("stock-detail-chart-complete".equals(event)) {
            metrics.snapshot("chart", sync.startedAt);
        } else if ("stock-detail-quote".equals(event) && "SNAPSHOT".equals(fields.get("kind"))) {
            metrics.snapshot("quote", sync.startedAt);
        }
    }

    public int size(Sync sync, String event, Map<String, ?> fields) {
        return publisher.detailFrameSize(event, payload(sync, fields, eventTraceId(sync, event)));
    }

    private String eventTraceId(Sync sync, String event) {
        var requestTrace = StockChartTrace.current();
        return event.startsWith("stock-detail-history-") && requestTrace != null ? requestTrace : sync.traceId();
    }

    private Map<String, Object> payload(Sync sync, Map<String, ?> fields, String traceId) {
        var request = sync.request();
        var values = new java.util.LinkedHashMap<String, Object>();
        values.put("streamEpoch", request.streamEpoch());
        values.put("selectionVersion", request.selectionVersion());
        values.put("syncVersion", sync.version);
        if (traceId != null) {
            values.put("traceId", traceId);
        }
        values.put("stockCode", request.stockCode());
        values.put("interval", request.interval());
        values.put("rangeMonths", request.rangeMonths());
        if (request.startDate() != null) {
            values.put("startDate", request.startDate());
            values.put("endDate", request.endDate());
        }
        values.putAll(fields);
        return values;
    }

    public record Sync(Selection selection, long version, long startedAt, String traceId, CountDownLatch invalidated) {
        public long memberId() { return selection.identity.memberId(); }
        public StockDetailSelectionRequest request() { return selection.request; }
    }

    public static final class Selection {
        private final Identity identity;
        private final long startedAt;
        private final String traceId = "chart-" + UUID.randomUUID();
        private final StockDetailSelectionRequest request;
        private final long connectionVersion;
        private final CompletableFuture<Void> accepted = new CompletableFuture<>();
        private volatile long syncVersion;
        private volatile CountDownLatch invalidated = new CountDownLatch(1);

        private Selection(Identity identity, StockDetailSelectionRequest request, long connectionVersion, long startedAt) {
            this.identity = identity;
            this.startedAt = startedAt;
            this.request = request;
            this.connectionVersion = connectionVersion;
        }
    }
}
