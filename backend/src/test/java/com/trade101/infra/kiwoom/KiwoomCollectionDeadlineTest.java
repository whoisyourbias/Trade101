package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.trade101.global.error.BusinessException;
import com.trade101.global.observability.StockChartTrace;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.time.CollectionDeadline;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi;
import com.trade101.infra.kiwoom.auth.KiwoomTokenProvider;
import com.trade101.infra.kiwoom.client.KiwoomRestClient;
import com.trade101.infra.kiwoom.config.KiwoomConfig;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import com.trade101.infra.kiwoom.error.KiwoomException;
import com.trade101.domain.stock.dto.StockDetailSelectionRequest.Interval;
import com.trade101.infra.kiwoom.adapter.KiwoomStockChartAdapter;
import com.trade101.infra.kiwoom.api.stock.KiwoomStockChartApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import java.io.IOException;
import java.time.LocalDate;
import java.util.concurrent.CancellationException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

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
    @DisplayName("제한 대기 중 선택이 끝나면 과거 요청을 보내지 않고 새 선택이 바로 같은 한도를 사용한다")
    void intradayPage_skipsTransportAndLeavesSlotAvailable_whenSelectionEndsDuringWait() {
        // given
        var credentials = org.mockito.Mockito.mock(KiwoomCredentialProvider.class);
        org.mockito.Mockito.when(credentials.getMemberCredential(7L)).thenReturn(credential);
        var adapter = new KiwoomStockChartAdapter(new KiwoomStockChartApi(deadlineClient), credentials);
        enqueueToken(TOKEN);
        deadlineTokens.get(credential, deadline(Duration.ofSeconds(3)));
        server.enqueue(200, "{\"return_code\":0,\"result_list\":[]}", Duration.ZERO);
        limiter.dispatch(credential.appKey(), "ka11079", Duration.ZERO, () -> true);
        var started = time.nanoTime();
        var day = LocalDate.of(2026, 12, 15);

        // when
        var failure = catchThrowable(() -> adapter.intradayPage(7L, "005930", Interval.SECOND,
                day.atTime(9, 0), day.atTime(10, 0), Optional.empty(), () -> time.nanoTime() == started));

        // then
        assertThat(failure).isInstanceOf(CancellationException.class);
        assertThat(server.requests()).extracting(request -> request.path()).containsExactly("/oauth2/token");
        assertThat(time.nanoTime() - started).isEqualTo(Duration.ofSeconds(1).toNanos());
        assertThat(limiter.dispatch(credential.appKey(), "ka11079", Duration.ZERO, () -> "new")).isEqualTo("new");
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

    @ParameterizedTest
    @ValueSource(strings = {"ka11079", "ka11080", "ka11081", "ka11082", "ka11083"})
    @DisplayName("차트 응답마다 제한 대기부터 본문 수신까지의 호출 시간 한 건과 단계별 시간을 기록한다")
    void read_recordsProviderPhases_whenChartTraceIsActive(String apiId) {
        // given
        enqueueToken(TOKEN);
        deadlineTokens.get(credential, deadline(Duration.ofSeconds(3)));
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);

        // when
        var phases = capturePhases(() -> deadlineClient.post(credential, "/api/dostk/chart", apiId, Map.of(),
                Optional.empty(), deadline(Duration.ofSeconds(3))));

        // then
        assertThat(phases).allMatch(message -> message.contains("traceId=chart-provider-stage"));
        long measured = duration(phases, "kiwoom_rate_wait") + duration(phases, "kiwoom_credential_check")
                + duration(phases, "kiwoom_headers") + duration(phases, "kiwoom_body_read");
        assertThat(duration(phases, "kiwoom_call")).isGreaterThanOrEqualTo(measured);
        assertThat(duration(phases, "kiwoom_json_decode")).isNotNegative();
    }

    @Test
    @DisplayName("토큰 발급과 순위 조회, 취소 및 실패한 차트 요청은 성공 호출에 포함하지 않는다")
    void read_excludesCallDuration_whenChartResponseIsMissingOrInvalid() {
        // given
        enqueueToken(TOKEN);
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        server.enqueue(200, "{\"return_code\":1700}", Duration.ZERO);
        server.enqueue(200, "{\"return_code\":0}", Map.of("cont-yn", "Y"));

        // when
        var phases = capturePhases(() -> {
            rank(deadline(Duration.ofSeconds(3)));
            var cancelled = catchThrowable(() -> deadlineClient.post(credential, "/api/dostk/chart", "ka11079",
                    Map.of(), Optional.empty(), deadline(Duration.ofSeconds(3)), () -> {
                        throw new CancellationException();
                    }));
            assertThat(cancelled).isInstanceOf(CancellationException.class);
            for (String apiId : List.of("ka11080", "ka11081")) {
                var failure = catchThrowable(() -> deadlineClient.post(credential, "/api/dostk/chart", apiId,
                        Map.of(), Optional.empty(), deadline(Duration.ofSeconds(3))));
                assertThat(failure).isInstanceOf(KiwoomException.class);
            }
        });

        // then
        assertThat(phases).anyMatch(message -> message.contains("phase=kiwoom_cancelled"))
                .noneMatch(message -> message.contains("phase=kiwoom_call "));
        assertThat(server.requests()).hasSize(4);
    }

    private static List<String> capturePhases(Runnable action) {
        var logger = (Logger) LoggerFactory.getLogger(StockChartTrace.class);
        var originalLevel = logger.getLevel();
        var captured = new ListAppender<ILoggingEvent>();
        captured.start();
        logger.addAppender(captured);
        logger.setLevel(Level.DEBUG);

        try (var trace = StockChartTrace.open("chart-provider-stage")) {
            action.run();
            return captured.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        } finally {
            logger.detachAppender(captured);
            logger.setLevel(originalLevel);
            captured.stop();
        }
    }

    private static long duration(List<String> phases, String name) {
        String marker = "phase=" + name + " elapsedNanos=";
        var matches = phases.stream().filter(message -> message.contains(marker)).toList();
        assertThat(matches).as(name).hasSize(1);
        String message = matches.get(0);
        return Long.parseLong(message.substring(message.indexOf(marker) + marker.length()));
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
