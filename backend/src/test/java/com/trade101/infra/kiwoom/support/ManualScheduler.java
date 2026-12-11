package com.trade101.infra.kiwoom.support;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.PriorityQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.Delayed;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 테스트가 시간을 직접 앞당기는 스케줄러. 작업은 {@link #advance(Duration)}를 호출한 스레드에서
 * 예약 시각 순서대로, 같은 시각이면 예약한 순서대로 실행된다.
 */
public final class ManualScheduler implements ScheduledExecutorService {
    private final Object lock = new Object();
    private final PriorityQueue<Task<?>> queue = new PriorityQueue<>();
    private final AtomicLong sequence = new AtomicLong();
    private long now;
    private boolean shutdown;

    public long now() {
        synchronized (lock) {
            return now;
        }
    }

    public void advance(Duration duration) {
        advanceAndGetNextDelay(duration);
    }

    private Duration advanceAndGetNextDelay(Duration duration) {
        if (duration.isNegative()) {
            throw new IllegalArgumentException("Time cannot move backwards");
        }
        long target;
        synchronized (lock) {
            target = now + duration.toNanos();
        }
        while (true) {
            Task<?> next;
            synchronized (lock) {
                next = queue.peek();
                if (next == null || next.at > target) {
                    now = target;
                    return next == null ? null : Duration.ofNanos(next.at - now);
                }
                queue.poll();
                now = Math.max(now, next.at);
            }
            next.run();
        }
    }

    public void runPending() {
        advance(Duration.ZERO);
    }

    /** 즉시 실행할 콜백을 모두 처리한 시점의 다음 예약만 대기 시간으로 반환한다. */
    public Duration awaitNextScheduledDelay(Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() - deadline < 0) {
            Duration delay = advanceAndGetNextDelay(Duration.ZERO);
            if (delay != null) {
                return delay;
            }
            Thread.sleep(5);
        }
        throw new AssertionError("예약 작업이 없습니다. " + snapshot());
    }

    public int pendingCount() {
        synchronized (lock) {
            return (int) queue.stream().filter(task -> !task.isCancelled()).count();
        }
    }

    String snapshot() {
        synchronized (lock) {
            var pending = queue.stream().sorted()
                    .map(task -> Duration.ofNanos(task.at - now))
                    .toList();
            return "now=" + Duration.ofNanos(now) + ", delays=" + pending;
        }
    }

    public Duration nextDelay() {
        synchronized (lock) {
            return queue.stream().filter(task -> !task.isCancelled()).findFirst()
                    .map(task -> Duration.ofNanos(task.at - now))
                    .orElse(null);
        }
    }

    @Override
    public void execute(Runnable command) {
        schedule(command, 0, TimeUnit.NANOSECONDS);
    }

    @Override
    public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
        return schedule(Executors.callable(command), delay, unit);
    }

    @Override
    public <V> ScheduledFuture<V> schedule(Callable<V> callable, long delay, TimeUnit unit) {
        synchronized (lock) {
            if (shutdown) {
                throw new java.util.concurrent.RejectedExecutionException("Scheduler shut down");
            }
            var task = new Task<>(callable, now + Math.max(0, unit.toNanos(delay)), sequence.getAndIncrement());
            queue.add(task);
            return task;
        }
    }

    @Override
    public ScheduledFuture<?> scheduleAtFixedRate(Runnable command, long initialDelay, long period, TimeUnit unit) {
        throw new UnsupportedOperationException("Repeating tasks are not supported");
    }

    @Override
    public ScheduledFuture<?> scheduleWithFixedDelay(Runnable command, long initialDelay, long delay, TimeUnit unit) {
        throw new UnsupportedOperationException("Repeating tasks are not supported");
    }

    @Override
    public void shutdown() {
        synchronized (lock) {
            shutdown = true;
        }
    }

    @Override
    public List<Runnable> shutdownNow() {
        synchronized (lock) {
            shutdown = true;
            List<Runnable> pending = new ArrayList<>(queue);
            queue.clear();
            return pending;
        }
    }

    @Override
    public boolean isShutdown() {
        synchronized (lock) {
            return shutdown;
        }
    }

    @Override
    public boolean isTerminated() {
        synchronized (lock) {
            return shutdown && queue.isEmpty();
        }
    }

    @Override
    public boolean awaitTermination(long timeout, TimeUnit unit) {
        return isTerminated();
    }

    @Override
    public <T> Future<T> submit(Callable<T> task) {
        return schedule(task, 0, TimeUnit.NANOSECONDS);
    }

    @Override
    public <T> Future<T> submit(Runnable task, T result) {
        return schedule(Executors.callable(task, result), 0, TimeUnit.NANOSECONDS);
    }

    @Override
    public Future<?> submit(Runnable task) {
        return schedule(task, 0, TimeUnit.NANOSECONDS);
    }

    @Override
    public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks) {
        throw new UnsupportedOperationException("Blocking invocation is not supported");
    }

    @Override
    public <T> List<Future<T>> invokeAll(Collection<? extends Callable<T>> tasks, long timeout, TimeUnit unit) {
        throw new UnsupportedOperationException("Blocking invocation is not supported");
    }

    @Override
    public <T> T invokeAny(Collection<? extends Callable<T>> tasks) {
        throw new UnsupportedOperationException("Blocking invocation is not supported");
    }

    @Override
    public <T> T invokeAny(Collection<? extends Callable<T>> tasks, long timeout, TimeUnit unit) {
        throw new UnsupportedOperationException("Blocking invocation is not supported");
    }

    private final class Task<V> implements ScheduledFuture<V>, Runnable {
        private final Callable<V> callable;
        private final long at;
        private final long order;
        private boolean cancelled;
        private boolean done;
        private V result;
        private Throwable failure;

        private Task(Callable<V> callable, long at, long order) {
            this.callable = callable;
            this.at = at;
            this.order = order;
        }

        @Override
        public void run() {
            synchronized (lock) {
                if (cancelled || done) {
                    return;
                }
            }
            V value = null;
            Throwable error = null;
            try {
                value = callable.call();
            } catch (Throwable throwable) {
                error = throwable;
            }
            synchronized (lock) {
                result = value;
                failure = error;
                done = true;
            }
        }

        @Override
        public long getDelay(TimeUnit unit) {
            synchronized (lock) {
                return unit.convert(at - now, TimeUnit.NANOSECONDS);
            }
        }

        @Override
        public int compareTo(Delayed other) {
            var task = (Task<?>) other;
            int byTime = Long.compare(at, task.at);
            return byTime != 0 ? byTime : Long.compare(order, task.order);
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            synchronized (lock) {
                if (done || cancelled) {
                    return false;
                }
                cancelled = true;
                queue.remove(this);
                return true;
            }
        }

        @Override
        public boolean isCancelled() {
            synchronized (lock) {
                return cancelled;
            }
        }

        @Override
        public boolean isDone() {
            synchronized (lock) {
                return done || cancelled;
            }
        }

        @Override
        public V get() throws ExecutionException {
            synchronized (lock) {
                if (cancelled) {
                    throw new java.util.concurrent.CancellationException();
                }
                if (!done) {
                    throw new IllegalStateException("Task has not run; advance the scheduler first");
                }
                if (failure != null) {
                    throw new ExecutionException(failure);
                }
                return result;
            }
        }

        @Override
        public V get(long timeout, TimeUnit unit) throws ExecutionException, TimeoutException {
            return get();
        }
    }
}
