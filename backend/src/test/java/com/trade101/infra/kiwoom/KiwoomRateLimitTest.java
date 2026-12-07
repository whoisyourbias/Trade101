package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.auth.EnvironmentKiwoomCredentialProvider;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.client.KiwoomRateLimiter;
import com.trade101.infra.kiwoom.client.KiwoomRestClient;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.DisplayName;

class KiwoomRateLimitTest extends KiwoomBusinessTestSupport {
    KiwoomRateLimitTest() throws IOException {}

    @Test
    void serviceAndFixedMemberShareRateLimitAfterTokenRefresh() {
        var properties = new KiwoomProperties();
        properties.setAppKey(credential.appKey());
        properties.setSecretKey(credential.secretKey());
        var credentials = new EnvironmentKiwoomCredentialProvider(properties);
        enqueueToken("old");
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        post(credentials.getServiceCredential(), null);
        tokens.invalidate(credential, tokens.get(credential));

        enqueueToken("new");
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        post(credentials.getMemberCredential(properties.getFixedMemberId()), null);

        var requests = server.requests();
        assertThat(requests).hasSize(4);
        assertThat(requests.get(2).receivedAtNanos()).isZero();
        assertThat(requests.get(3).receivedAtNanos() - requests.get(1).receivedAtNanos()).isEqualTo(1_000_000_000);
    }

    @Test
    void deadlineOvershootPreventsBusinessTransmission() {
        var late = new KiwoomRateLimiter(time::nanoTime, wait -> time.advance(wait.plusNanos(1)));
        client = new KiwoomRestClient(http, late, mapper, tokens);
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        post();

        assertThatThrownBy(this::post).hasMessage(ErrorCode.KIWOOM_RATE_LIMIT.getMessage());
        assertThat(server.requests()).hasSize(2);
    }

    @Test
    void remoteLimitIsNeverRetriedAndAnotherAppKeyIsIndependent() {
        enqueueToken("first");
        server.enqueue(200, "{\"return_code\":1700}", Duration.ZERO);
        assertThatThrownBy(this::post).hasMessage(ErrorCode.KIWOOM_RATE_LIMIT.getMessage());
        assertThat(server.requests()).hasSize(2);

        enqueueToken("second");
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        post(new KiwoomCredential("different-app", "secret"), null);

        assertThat(server.requests()).hasSize(4).allSatisfy(request -> assertThat(request.receivedAtNanos()).isZero());
    }

    @Test
    void firstDispatchPauseCannotCollapseTheServerArrivalInterval() throws Exception {
        var paused = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        pauseFirstBusinessDispatch(paused, release);
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        var executor = Executors.newSingleThreadExecutor();
        var second = new FutureTask<>(() -> post());
        var waitingThread = new Thread(second, "kiwoom-second-dispatch");
        try {
            var first = executor.submit(() -> post());
            assertThat(paused.await(5, TimeUnit.SECONDS)).isTrue();
            // The first request's old reservation would have expired before the second starts.
            time.advance(Duration.ofSeconds(1));
            waitingThread.start();
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500);
            while (waitingThread.getState() != Thread.State.TIMED_WAITING && !second.isDone()
                    && System.nanoTime() < deadline) {
                Thread.sleep(1);
            }
            assertThat(waitingThread.getState()).isEqualTo(Thread.State.TIMED_WAITING);
            assertThat(server.requests()).hasSize(1);

            release.countDown();
            first.get(5, TimeUnit.SECONDS);
            second.get(5, TimeUnit.SECONDS);

            var requests = server.requests();
            assertThat(requests).hasSize(3);
            assertThat(requests.get(1).receivedAtNanos()).isEqualTo(1_000_000_000L);
            assertThat(requests.get(2).receivedAtNanos() - requests.get(1).receivedAtNanos())
                    .isGreaterThanOrEqualTo(1_000_000_000L);
        } finally {
            release.countDown();
            executor.shutdownNow();
            waitingThread.join(5000);
        }
    }

    @Test
    void waitingForAnInFlightDispatchConsumesTheOneSecondDeadline() throws Exception {
        var paused = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        pauseFirstBusinessDispatch(paused, release);
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var first = executor.submit(() -> post());
            assertThat(paused.await(5, TimeUnit.SECONDS)).isTrue();
            time.advance(Duration.ofSeconds(1));

            assertThatThrownBy(this::post).hasMessage(ErrorCode.KIWOOM_RATE_LIMIT.getMessage());
            assertThat(server.requests()).hasSize(1);

            release.countDown();
            first.get(5, TimeUnit.SECONDS);
            assertThat(server.requests()).hasSize(2);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("인기 순위 조회는 모의투자 초당 한 번 상한을 적용한다")
    void dispatch_spacesRankingRequests_whenMockTradingLimitApplies() {
        // given
        var allowedWait = Duration.ofSeconds(1);

        // when
        long first = limiter.dispatch("app", "ka00198", allowedWait, time::nanoTime);
        long second = limiter.dispatch("app", "ka00198", allowedWait, time::nanoTime);

        // then
        assertThat(second - first).isEqualTo(1_000_000_000L);
    }

    private void pauseFirstBusinessDispatch(CountDownLatch paused, CountDownLatch release) {
        enqueueToken("token");
        tokens.get(credential);
        var first = new AtomicBoolean(true);
        var delayed = http.mutate().requestInterceptor((request, body, execution) -> {
            if (first.getAndSet(false)) {
                paused.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new AssertionError("First dispatch was not released");
                    }
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new IOException(failure);
                }
            }
            return execution.execute(request, body);
        }).build();
        client = new KiwoomRestClient(delayed, limiter, mapper, tokens);
    }
}
