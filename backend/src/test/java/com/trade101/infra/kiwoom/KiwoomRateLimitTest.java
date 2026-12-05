package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.auth.EnvironmentKiwoomCredentialProvider;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.client.KiwoomRateLimiter;
import com.trade101.infra.kiwoom.client.KiwoomRestClient;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class KiwoomRateLimitTest extends KiwoomBusinessTestSupport {
    KiwoomRateLimitTest() throws java.io.IOException {}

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
}
