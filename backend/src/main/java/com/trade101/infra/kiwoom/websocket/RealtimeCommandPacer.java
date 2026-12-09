package com.trade101.infra.kiwoom.websocket;

import com.trade101.infra.kiwoom.config.KiwoomProperties;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 앱키·명령별 REG·REMOVE 전송 간격을 맞춘다. 키움은 연결이 아니라 앱키 단위로 초당 건수를 세므로(105110)
 * 연결 객체가 바뀌어도 같은 기록을 이어 쓴다. LOGIN·PING은 세지 않는다.
 */
@Component
public final class RealtimeCommandPacer implements DisposableBean {
    public enum Command {
        REG, REMOVE
    }

    /** 전송 허가. 허가 전에 취소하면 자리를 쓰지 않는다. */
    public interface Permit {
        CompletionStage<Void> granted();

        boolean cancel();
    }

    private static final long WINDOW = TimeUnit.SECONDS.toNanos(1);

    private record Key(String appKey, Command command) {}

    private static final class Window {
        private final ArrayDeque<Long> sentAt = new ArrayDeque<>();
        private final ArrayDeque<Waiter> waiting = new ArrayDeque<>();
        private ScheduledFuture<?> wakeup;
    }

    private final class Waiter implements Permit {
        private final Key key;
        private final CompletableFuture<Void> grant = new CompletableFuture<>();

        private Waiter(Key key) {
            this.key = key;
        }

        @Override
        public CompletionStage<Void> granted() {
            return grant.minimalCompletionStage();
        }

        @Override
        public boolean cancel() {
            synchronized (lock) {
                var window = windows.get(key);
                if (window == null || !window.waiting.remove(this)) {
                    return false;
                }
            }
            return grant.cancel(false);
        }
    }

    private final Object lock = new Object();
    private final Map<Key, Window> windows = new HashMap<>();
    private final LongSupplier clock;
    private final ScheduledExecutorService scheduler;
    private final boolean ownsScheduler;
    private final int limit;

    @Autowired
    public RealtimeCommandPacer(KiwoomProperties properties) {
        this(System::nanoTime, Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "kiwoom-realtime-pacer");
            thread.setDaemon(true);
            return thread;
        }), properties.getRealtime().getMaxCommandsPerSecond(), true);
    }

    RealtimeCommandPacer(LongSupplier clock, ScheduledExecutorService scheduler, int limit) {
        this(clock, scheduler, limit, false);
    }

    private RealtimeCommandPacer(LongSupplier clock, ScheduledExecutorService scheduler, int limit,
            boolean ownsScheduler) {
        if (limit < 1) {
            throw new IllegalArgumentException("Realtime command limit must be at least 1");
        }
        this.clock = clock;
        this.scheduler = scheduler;
        this.limit = limit;
        this.ownsScheduler = ownsScheduler;
    }

    public Permit acquire(String appKey, Command command) {
        var waiter = new Waiter(new Key(appKey, command));
        List<Waiter> ready;
        synchronized (lock) {
            windows.computeIfAbsent(waiter.key, key -> new Window()).waiting.add(waiter);
            ready = drain(waiter.key);
        }
        ready.forEach(granted -> granted.grant.complete(null));
        return waiter;
    }

    private void wake(Key key) {
        List<Waiter> ready;
        synchronized (lock) {
            var window = windows.get(key);
            if (window == null) {
                return;
            }
            window.wakeup = null;
            ready = drain(key);
        }
        ready.forEach(granted -> granted.grant.complete(null));
    }

    // lock 안에서 호출한다. 허가할 대기자를 꺼내고, 남은 대기자가 있으면 다음 빈자리 시각에 깨운다.
    private List<Waiter> drain(Key key) {
        var window = windows.get(key);
        long now = clock.getAsLong();
        while (!window.sentAt.isEmpty() && window.sentAt.peekFirst() <= now - WINDOW) {
            window.sentAt.pollFirst();
        }
        List<Waiter> ready = new ArrayList<>();
        while (!window.waiting.isEmpty() && window.sentAt.size() < limit) {
            ready.add(window.waiting.pollFirst());
            window.sentAt.addLast(now);
        }
        if (window.waiting.isEmpty()) {
            if (window.wakeup != null) {
                window.wakeup.cancel(false);
                window.wakeup = null;
            }
            if (window.sentAt.isEmpty()) {
                windows.remove(key);
            }
        } else if (window.wakeup == null) {
            long delay = window.sentAt.peekFirst() + WINDOW - now;
            window.wakeup = scheduler.schedule(() -> wake(key), delay, TimeUnit.NANOSECONDS);
        }
        return ready;
    }

    @Override
    public void destroy() {
        if (ownsScheduler) {
            scheduler.shutdownNow();
        }
    }
}
