package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.auth.EnvironmentKiwoomCredentialProvider;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.client.KiwoomRateLimiter;
import com.trade101.infra.kiwoom.client.KiwoomRateLimiterFixture;
import com.trade101.infra.kiwoom.client.KiwoomRestClient;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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
    @DisplayName("같은 앱키의 업무 조회와 토큰 발급은 독립적으로 전송된다")
    void post_doesNotShareLimitWithTokenIssue_sameAppKeyDifferentTr() {
        // given
        enqueueToken("initial");
        tokens.get(credential);
        enqueueToken("another");
        new KiwoomAuthApi(http, limiter, mapper).issue(credential);
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);

        // when
        post();

        // then
        var requests = server.requests();
        assertThat(requests).extracting(request -> request.path())
                .containsExactly("/oauth2/token", "/oauth2/token", "/api/dostk/stkinfo");
        assertThat(requests.get(2).receivedAtNanos()).isEqualTo(requests.get(1).receivedAtNanos());
    }

    @Test
    @DisplayName("첫 전송이 지연되어도 기한 경계에서 허용된 두 번째 전송과의 간격은 1초다")
    void post_preservesArrivalInterval_firstDispatchDelayed() throws Exception {
        // given
        var paused = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var secondStarted = new CountDownLatch(1);
        var continueSecond = new CountDownLatch(1);
        pauseFirstBusinessDispatch(paused, release, secondStarted, continueSecond);
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        var firstExecutor = Executors.newSingleThreadExecutor();
        var secondExecutor = Executors.newSingleThreadExecutor(task -> new Thread(task, "kiwoom-second-dispatch"));
        try {
            // when
            var first = firstExecutor.submit(() -> post());
            await(paused);
            // 전송 전에 한도 슬롯을 예약하는 구현이라면 이 시점에 첫 슬롯이 만료된다.
            time.advance(Duration.ofSeconds(1));
            var second = secondExecutor.submit(() -> post());
            await(secondStarted);
            assertThat(server.requests()).hasSize(1);
            release.countDown();
            first.get(5, TimeUnit.SECONDS);
            continueSecond.countDown();
            second.get(5, TimeUnit.SECONDS);

            // then
            var requests = server.requests();
            assertThat(requests).hasSize(3);
            assertThat(requests.get(1).receivedAtNanos()).isEqualTo(Duration.ofSeconds(1).toNanos());
            assertThat(requests.get(2).receivedAtNanos() - requests.get(1).receivedAtNanos())
                    .isEqualTo(Duration.ofSeconds(1).toNanos());
        } finally {
            release.countDown();
            continueSecond.countDown();
            firstExecutor.shutdownNow();
            secondExecutor.shutdownNow();
        }
    }

    @Test
    @DisplayName("첫 전송 진행 중 대기 기한이 지나면 두 번째 업무 요청은 전송되지 않는다")
    void post_rejectsWithoutTransmission_deadlineElapsedDuringInFlightDispatch() throws Exception {
        // given
        var paused = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var lockContended = new CountDownLatch(1);
        var finishLockAttempt = new CountDownLatch(1);
        var controlledLimiter = KiwoomRateLimiterFixture.withDispatchLocks(time::nanoTime, time::advance,
                () -> new ReentrantLock() {
                    @Override
                    public boolean tryLock(long timeout, TimeUnit unit) throws InterruptedException {
                        if (super.tryLock(0, unit)) {
                            return true;
                        }
                        assertThat(unit.toNanos(timeout)).isEqualTo(Duration.ofSeconds(1).toNanos());
                        lockContended.countDown();
                        await(finishLockAttempt);
                        return super.tryLock(0, unit);
                    }
                });
        pauseFirstBusinessDispatch(paused, release, controlledLimiter);
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        var firstExecutor = Executors.newSingleThreadExecutor();
        var secondExecutor = Executors.newSingleThreadExecutor();
        try {
            // when
            var first = firstExecutor.submit(() -> post());
            await(paused);
            var second = secondExecutor.submit(() -> post());
            await(lockContended);
            assertThat(server.requests()).hasSize(1);
            release.countDown();
            first.get(5, TimeUnit.SECONDS);
            // 잠금을 얻을 때 직전 전송의 슬롯도 만료되어, 기한 검사만 전송을 막을 수 있다.
            time.advance(Duration.ofSeconds(1).plusNanos(1));
            finishLockAttempt.countDown();

            // then
            assertThatThrownBy(() -> second.get(5, TimeUnit.SECONDS))
                    .hasCauseInstanceOf(BusinessException.class)
                    .hasRootCauseMessage(ErrorCode.KIWOOM_RATE_LIMIT.getMessage());
            assertThat(server.requests()).hasSize(2);
        } finally {
            release.countDown();
            finishLockAttempt.countDown();
            firstExecutor.shutdownNow();
            secondExecutor.shutdownNow();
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

    @Test
    @DisplayName("종목 코드만 다른 주식기본정보 요청은 호출 한도를 공유한다")
    void post_sharesRateLimit_sameAppKeyAndTrWithDifferentStockCodes() {
        // given
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);

        // when
        post();
        client.post(credential, "/api/dostk/stkinfo", "ka10001",
                Map.of("stk_cd", "000660"), Optional.empty());

        // then
        var requests = server.requests().stream()
                .filter(request -> "ka10001".equals(request.headers().getFirst("api-id")))
                .toList();
        assertThat(requests).hasSize(2);
        assertThat(requests).extracting(request -> mapper.readTree(request.body()).path("stk_cd").stringValue(""))
                .containsExactly("005930", "000660");
        assertThat(requests.get(1).receivedAtNanos() - requests.get(0).receivedAtNanos())
                .isEqualTo(Duration.ofSeconds(1).toNanos());
    }

    private void pauseFirstBusinessDispatch(CountDownLatch paused, CountDownLatch release,
                                            CountDownLatch secondStarted, CountDownLatch continueSecond) {
        var secondFirstSample = new AtomicBoolean(true);
        var controlledLimiter = new KiwoomRateLimiter(() -> {
            long now = time.nanoTime();
            if (Thread.currentThread().getName().equals("kiwoom-second-dispatch")
                    && secondFirstSample.getAndSet(false)) {
                secondStarted.countDown();
                await(continueSecond);
            }
            return now;
        }, time::advance);
        pauseFirstBusinessDispatch(paused, release, controlledLimiter);
    }

    private void pauseFirstBusinessDispatch(CountDownLatch paused, CountDownLatch release,
                                            KiwoomRateLimiter controlledLimiter) {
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
        client = new KiwoomRestClient(delayed, controlledLimiter, mapper, tokens);
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failure);
        }
    }
}
