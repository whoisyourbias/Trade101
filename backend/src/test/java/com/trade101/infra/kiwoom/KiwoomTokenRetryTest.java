package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.error.KiwoomException;
import com.trade101.infra.kiwoom.support.KiwoomStubServer;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class KiwoomTokenRetryTest extends KiwoomBusinessTestSupport {
    KiwoomTokenRetryTest() throws java.io.IOException {}

    @Test
    void retriesOnceAndConsumesAnotherBusinessSlot() {
        enqueueToken("old");
        server.enqueue(200, "{\"return_code\":8005}", Duration.ZERO);
        enqueueToken("fresh");
        server.enqueue(200, "{\"return_code\":8005}", Duration.ZERO);

        assertThatThrownBy(this::post).hasMessage(ErrorCode.KIWOOM_UPSTREAM_ERROR.getMessage());

        var requests = server.requests();
        assertThat(requests).extracting(KiwoomStubServer.Request::path)
                .containsExactly("/oauth2/token", "/api/dostk/stkinfo", "/oauth2/token", "/api/dostk/stkinfo");
        assertThat(requests.get(1).headers().getFirst("Authorization")).isEqualTo("Bearer old");
        assertThat(requests.get(3).headers().getFirst("Authorization")).isEqualTo("Bearer fresh");
        assertThat(requests.get(3).receivedAtNanos() - requests.get(1).receivedAtNanos()).isEqualTo(1_000_000_000);
    }

    @Test
    void lateInvalidTokenResponseReusesTheNewGeneration() throws Exception {
        enqueueToken("old");
        tokens.get(credential);
        var firstReceived = new CountDownLatch(1);
        var releaseFirst = new CountDownLatch(1);
        server.enqueue(200, "{\"return_code\":8005}", () -> {
            firstReceived.countDown();
            await(releaseFirst);
        });
        server.enqueue(200, "{\"return_code\":8005}", Duration.ZERO);
        enqueueToken("fresh");
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);

        var executor = Executors.newSingleThreadExecutor();
        try {
            var first = executor.submit(() -> post());
            assertThat(firstReceived.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(server.requests()).hasSize(2);
            post();
            releaseFirst.countDown();
            first.get(5, TimeUnit.SECONDS);

            var requests = server.requests();
            assertThat(requests.stream().filter(request -> request.path().equals("/oauth2/token"))).hasSize(2);
            var businessRequests = requests.stream()
                    .filter(request -> request.path().equals("/api/dostk/stkinfo")).toList();
            assertThat(businessRequests).extracting(request -> request.headers().getFirst("Authorization"))
                    .containsExactly("Bearer old", "Bearer old", "Bearer fresh", "Bearer fresh");
            assertThat(businessRequests).extracting(KiwoomStubServer.Request::receivedAtNanos)
                    .containsExactly(0L, 1_000_000_000L, 2_000_000_000L, 3_000_000_000L);
        } finally {
            releaseFirst.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void invalidTokenFromRevocationIsNotReusedForBusinessCalls() {
        enqueueToken("old");
        tokens.get(credential);
        server.enqueue(200, "{\"return_code\":8005}", Duration.ZERO);
        enqueueToken("fresh");
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);

        assertThatThrownBy(() -> tokens.revoke(credential)).isInstanceOfSatisfying(KiwoomException.class,
                error -> assertThat(error.isInvalidToken()).isTrue());
        post();

        var requests = server.requests();
        assertThat(requests).extracting(KiwoomStubServer.Request::path)
                .containsExactly("/oauth2/token", "/oauth2/revoke", "/oauth2/token", "/api/dostk/stkinfo");
        assertThat(requests.get(3).headers().getFirst("Authorization")).isEqualTo("Bearer fresh");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for the second request");
            }
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failure);
        }
    }
}
