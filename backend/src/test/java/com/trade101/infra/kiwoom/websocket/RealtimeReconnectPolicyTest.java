package com.trade101.infra.kiwoom.websocket;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.websocket.RealtimeReconnectPolicy.Action;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RealtimeReconnectPolicyTest {
    private static final RuntimeException TRANSIENT = new IllegalStateException("Transport failed");

    @Test
    @DisplayName("기준 간격은 1초부터 두 배씩 늘고 30초에서 멈춘다")
    void onFailure_doublesBaseDelayUpToThirtySeconds_failuresRepeat() {
        // given
        var policy = new RealtimeReconnectPolicy(() -> 0.999_999_999);

        // when
        List<Duration> delays = IntStream.range(0, 7).mapToObj(index -> policy.onFailure(TRANSIENT).delay()).toList();

        // then
        List<Long> seconds = delays.stream().map(delay -> Math.round(delay.toMillis() / 1000.0)).toList();
        assertEquals(List.of(1L, 2L, 4L, 8L, 16L, 30L, 30L), seconds);
    }

    @Test
    @DisplayName("실제 대기는 기준 간격의 절반 이상이고 기준 간격보다 짧다")
    void onFailure_spreadsDelayBetweenHalfAndFull_randomValueVaries() {
        // given
        var lowest = new RealtimeReconnectPolicy(() -> 0.0);
        var highest = new RealtimeReconnectPolicy(() -> 0.999_999_999);

        // when
        Duration shortest = lowest.onFailure(TRANSIENT).delay();
        Duration longest = highest.onFailure(TRANSIENT).delay();

        // then
        assertEquals(Duration.ofMillis(500), shortest);
        assertTrue(longest.compareTo(Duration.ofSeconds(1)) < 0);
        assertTrue(longest.compareTo(Duration.ofMillis(999)) >= 0);
    }

    @Test
    @DisplayName("복구에 성공하면 기준 간격을 1초로 되돌린다")
    void recovered_resetsBaseDelay_connectionRecovered() {
        // given
        var policy = new RealtimeReconnectPolicy(() -> 0.0);
        IntStream.range(0, 4).forEach(index -> policy.onFailure(TRANSIENT));

        // when
        policy.recovered();
        Duration delay = policy.onFailure(TRANSIENT).delay();

        // then
        assertEquals(Duration.ofMillis(500), delay);
        assertEquals(1, policy.attempt());
    }

    @Test
    @DisplayName("일시 장애는 백오프 뒤 다시 시도한다")
    void onFailure_retries_transientFailure() {
        // given
        var policy = new RealtimeReconnectPolicy(() -> 0.0);

        // when
        var decision = policy.onFailure(new CompletionException(TRANSIENT));

        // then
        assertEquals(Action.RETRY, decision.action());
    }

    @Test
    @DisplayName("키 오류·IP 미등록 토큰 실패와 알 수 없는 LOGIN 거절은 중단한다")
    void onFailure_givesUp_credentialRejectedOrLoginUnknown() {
        // given
        var policy = new RealtimeReconnectPolicy(() -> 0.0);

        // when
        var credential = policy.onFailure(KiwoomWebSocketClient.Failure.tokenUnavailable(KiwoomWebSocketClient.TokenFailure.CREDENTIAL_REJECTED));
        var login = policy.onFailure(KiwoomWebSocketClient.Failure.loginRejected(KiwoomWebSocketClient.LoginRejection.UNKNOWN, token()));

        // then
        assertEquals(Action.GIVE_UP, credential.action());
        assertEquals(Action.GIVE_UP, login.action());
    }

    @Test
    @DisplayName("일시적인 토큰 발급 실패는 다시 시도한다")
    void onFailure_retries_tokenIssueTransient() {
        // given
        var policy = new RealtimeReconnectPolicy(() -> 0.0);

        // when
        var decision = policy.onFailure(KiwoomWebSocketClient.Failure.tokenUnavailable(KiwoomWebSocketClient.TokenFailure.TRANSIENT));

        // then
        assertEquals(Action.RETRY, decision.action());
    }

    @Test
    @DisplayName("회원 키가 없거나 바뀌면 중단한다")
    void credentialUnavailable_givesUp_memberKeyChanged() {
        // given
        var policy = new RealtimeReconnectPolicy(() -> 0.0);

        // when
        var decision = policy.credentialUnavailable();

        // then
        assertEquals(Action.GIVE_UP, decision.action());
    }

    @Test
    @DisplayName("토큰 무효는 그 토큰을 버리고 새 토큰으로 한 번 다시 시도한다")
    void onFailure_retriesWithNewToken_tokenInvalid() {
        // given
        var policy = new RealtimeReconnectPolicy(() -> 0.0);
        var rejected = token();

        // when
        var decision = policy.onFailure(KiwoomWebSocketClient.Failure.loginRejected(
                KiwoomWebSocketClient.LoginRejection.TOKEN_INVALID, rejected));

        // then
        assertEquals(Action.RETRY_WITH_NEW_TOKEN, decision.action());
        assertSame(rejected, decision.rejectedToken());
        assertEquals(Duration.ofMillis(500), decision.delay());
    }

    @Test
    @DisplayName("새 토큰도 무효면 중단한다")
    void onFailure_givesUp_newTokenAlsoInvalid() {
        // given
        var policy = new RealtimeReconnectPolicy(() -> 0.0);
        var invalid = KiwoomWebSocketClient.Failure.loginRejected(KiwoomWebSocketClient.LoginRejection.TOKEN_INVALID, token());
        policy.onFailure(invalid);

        // when
        var decision = policy.onFailure(invalid);

        // then
        assertEquals(Action.GIVE_UP, decision.action());
    }

    @Test
    @DisplayName("새 토큰 시도가 일시 장애로 끝나면 백오프를 이어 가고 토큰 무효 횟수는 유지한다")
    void onFailure_keepsBackingOff_newTokenAttemptFailsTemporarily() {
        // given
        var policy = new RealtimeReconnectPolicy(() -> 0.0);
        var invalid = KiwoomWebSocketClient.Failure.loginRejected(KiwoomWebSocketClient.LoginRejection.TOKEN_INVALID, token());
        policy.onFailure(invalid);

        // when
        var transientDecision = policy.onFailure(TRANSIENT);
        var invalidAgain = policy.onFailure(invalid);

        // then
        assertEquals(Action.RETRY, transientDecision.action());
        assertEquals(Duration.ofSeconds(1), transientDecision.delay());
        assertEquals(Action.GIVE_UP, invalidAgain.action());
    }

    @Test
    @DisplayName("인증에 성공하면 토큰 무효 횟수를 0으로 되돌린다")
    void authenticated_resetsTokenInvalidCount_loginSucceeded() {
        // given
        var policy = new RealtimeReconnectPolicy(() -> 0.0);
        var invalid = KiwoomWebSocketClient.Failure.loginRejected(KiwoomWebSocketClient.LoginRejection.TOKEN_INVALID, token());
        policy.onFailure(invalid);

        // when
        policy.authenticated();
        var decision = policy.onFailure(invalid);

        // then
        assertEquals(Action.RETRY_WITH_NEW_TOKEN, decision.action());
    }

    private static AccessToken token() {
        return new AccessToken("rejected-token", Instant.now().plusSeconds(60));
    }
}
