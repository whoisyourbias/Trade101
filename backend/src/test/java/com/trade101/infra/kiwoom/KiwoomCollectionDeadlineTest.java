package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.time.CollectionDeadline;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi;
import com.trade101.infra.kiwoom.auth.KiwoomTokenProvider;
import com.trade101.infra.kiwoom.client.KiwoomRestClient;
import com.trade101.infra.kiwoom.config.KiwoomConfig;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class KiwoomCollectionDeadlineTest extends KiwoomBusinessTestSupport {
    private static final String TOKEN = "mock-private-token";
    private final KiwoomTokenProvider deadlineTokens;
    private final KiwoomRestClient deadlineClient;

    KiwoomCollectionDeadlineTest() throws IOException {
        var properties = new KiwoomProperties();
        properties.setBaseUrl(server.baseUrl());
        var transport = new KiwoomConfig(properties).kiwoomRestClient();
        deadlineTokens = new KiwoomTokenProvider(new KiwoomAuthApi(transport, limiter, mapper), time);
        deadlineClient = new KiwoomRestClient(transport, limiter, mapper, deadlineTokens);
    }

    @Test
    @DisplayName("최초 토큰 발급의 헤더가 지연되면 마감 시 순위 요청 없이 종료한다")
    void stopsColdTokenRequestAtDeadline() {
        server.enqueue(200, "{\"return_code\":0}", Duration.ofSeconds(4));
        long started = System.nanoTime();

        var failure = catchThrowable(() -> rank(deadline(Duration.ofMillis(600))));

        assertThat(failure).isInstanceOf(KiwoomException.class);
        assertThat(elapsed(started)).isLessThan(Duration.ofSeconds(2));
        assertThat(server.requests()).extracting(request -> request.path()).containsExactly("/oauth2/token");
    }

    @Test
    @DisplayName("공유 토큰 발급이 지연될 때 대기자의 만료로 진행 중인 발급을 취소하지 않는다")
    void followerExpiresWithoutCancellingTokenLeader() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        server.enqueue(200, """
                {"return_code":0,"token_type":"bearer","token":"%s","expires_dt":"20261205120000"}
                """.formatted(TOKEN), () -> {
            entered.countDown();
            try {
                release.await(4, TimeUnit.SECONDS);
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
            }
        });
        var leader = CompletableFuture.supplyAsync(() -> deadlineTokens.get(credential, deadline(Duration.ofSeconds(4))));

        try {
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
            var failure = catchThrowable(() -> deadlineTokens.get(credential, deadline(Duration.ofMillis(120))));
            assertThat(failure).isInstanceOf(KiwoomException.class);
            assertThat(leader).isNotDone();
        } finally {
            release.countDown();
        }
        assertThat(leader.get(2, TimeUnit.SECONDS)).isNotNull();
        assertThat(server.requests()).hasSize(1);
    }

    @Test
    @DisplayName("순위 본문이 조금씩 도착해도 마감 시간에 공급자 연결을 종료한다")
    void cancelsDrippingBody() throws Exception {
        enqueueToken(TOKEN);
        deadlineTokens.get(credential, deadline(Duration.ofSeconds(3)));
        var disconnected = new CountDownLatch(1);
        server.enqueueStreaming(output -> {
            try {
                for (int chunk = 0; chunk < 60; chunk++) {
                    output.write(' ');
                    output.flush();
                    Thread.sleep(50);
                }
            } catch (IOException failure) {
                disconnected.countDown();
            }
        });
        long started = System.nanoTime();

        var failure = catchThrowable(() -> rank(deadline(Duration.ofMillis(650))));

        assertThat(failure).isInstanceOfSatisfying(KiwoomException.class,
                error -> assertThat(error.isResponseReadTimeout()).isTrue());
        assertThat(elapsed(started)).isLessThan(Duration.ofSeconds(2));
        assertThat(disconnected.await(1, TimeUnit.SECONDS)).isTrue();
        assertThat(server.requests()).hasSize(2);
        var request = server.requests().get(1);
        assertThat(request.headers().getFirst("Content-Length"))
                .isEqualTo(Integer.toString(request.body().getBytes(StandardCharsets.UTF_8).length));
    }

    @Test
    @DisplayName("호출 한도 대기 중 만료되면 전송 슬롯을 소비하지 않는다")
    void expiredRateWaitDoesNotSendOrUseSlot() {
        enqueueToken(TOKEN);
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        var eventual = CollectionDeadline.after(Duration.ofSeconds(3), time::nanoTime);
        rank(eventual);
        var shortBudget = CollectionDeadline.after(Duration.ofMillis(250), time::nanoTime);

        var failure = catchThrowable(() -> rank(shortBudget));

        assertThat(failure).isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_RATE_LIMIT));
        assertThat(server.requests()).hasSize(2);
        time.advance(Duration.ofSeconds(1));
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        rank(eventual);
        assertThat(server.requests()).hasSize(3);
    }

    @Test
    @DisplayName("다른 요청이 전송 잠금을 잡고 있으면 마감된 대기 요청은 공급자에 보내지 않는다")
    void rank_doesNotDispatch_whenDeadlineExpiresWaitingForLock() throws Exception {
        // given
        enqueueToken(TOKEN);
        deadlineTokens.get(credential, deadline(Duration.ofSeconds(3)));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var current = CompletableFuture.runAsync(() -> limiter.dispatch(credential.appKey(), "ka00198",
                Duration.ofSeconds(1), () -> {
                    entered.countDown();
                    try {
                        if (!release.await(3, TimeUnit.SECONDS)) {
                            throw new AssertionError("Rate limiter holder was not released");
                        }
                    } catch (InterruptedException failure) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(failure);
                    }
                    return null;
                }));

        try {
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();

            // when
            var budget = deadline(Duration.ofMillis(200));
            var failure = catchThrowable(() -> rank(budget));

            // then
            assertThat(failure).isInstanceOfSatisfying(BusinessException.class,
                    error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_RATE_LIMIT));
            assertThat(budget.expired()).isTrue();
            assertThat(current).isNotDone();
            assertThat(server.requests()).hasSize(1);
        } finally {
            release.countDown();
        }
        current.get(2, TimeUnit.SECONDS);
        time.advance(Duration.ofSeconds(1));
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        rank(deadline(Duration.ofSeconds(3)));
        assertThat(server.requests()).hasSize(2);
    }

    @Test
    @DisplayName("응답 본문이 1MiB를 넘거나 끝이 잘못되면 값과 원문을 반환하지 않는다")
    void rejectsOversizeAndMalformedBodies() {
        enqueueToken(TOKEN);
        server.enqueue(200, "{\"return_code\":0,\"x\":\"" + "x".repeat(1024 * 1024) + "\"}", Duration.ZERO);
        server.enqueue(200, "{\"return_code\":0} " + TOKEN, Duration.ZERO);
        var budget = deadline(Duration.ofSeconds(5));

        assertThat(catchThrowable(() -> rank(budget))).isInstanceOf(KiwoomException.class);
        assertThat(catchThrowable(() -> rank(budget))).isInstanceOf(KiwoomException.class)
                .hasMessageNotContaining(TOKEN).hasNoCause();
        assertThat(server.requests()).hasSize(3);
    }

    private void rank(CollectionDeadline deadline) {
        deadlineClient.post(credential, "/api/dostk/stkinfo", "ka00198", Map.of("qry_tp", "1"),
                Optional.empty(), deadline);
    }

    private static CollectionDeadline deadline(Duration duration) {
        return CollectionDeadline.after(duration, System::nanoTime);
    }

    private static Duration elapsed(long started) {
        return Duration.ofNanos(System.nanoTime() - started);
    }
}
