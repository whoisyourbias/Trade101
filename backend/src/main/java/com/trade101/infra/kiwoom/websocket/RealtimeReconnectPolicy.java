package com.trade101.infra.kiwoom.websocket;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import java.time.Duration;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;

/**
 * 연결 하나의 재연결 판단. 기준 간격은 1초에서 두 배씩 늘어 30초에서 멈추고,
 * 실제 대기는 기준의 50~100%로 흩어 동시에 끊긴 연결들이 한꺼번에 몰리지 않게 한다.
 */
final class RealtimeReconnectPolicy {
    enum Action {
        RETRY, RETRY_WITH_NEW_TOKEN, GIVE_UP
    }

    /** {@code rejectedToken}은 {@link Action#RETRY_WITH_NEW_TOKEN}일 때 캐시에서 버릴 토큰이다. */
    record Decision(Action action, Duration delay, AccessToken rejectedToken) {
        @Override
        public String toString() {
            return "Decision[action=" + action + ", delay=" + delay + "]";
        }
    }

    private static final long BASE_MILLIS = 1_000;
    private static final long MAX_MILLIS = 30_000;
    // 새 토큰으로 한 번 더 시도한 뒤에도 무효면 토큰 문제가 아니라고 보고 멈춘다.
    private static final int MAX_CONSECUTIVE_TOKEN_INVALID = 2;
    private static final Decision GIVE_UP = new Decision(Action.GIVE_UP, Duration.ZERO, null);

    private final DoubleSupplier random;
    private int attempt;
    private int consecutiveTokenInvalid;

    RealtimeReconnectPolicy() {
        this(() -> ThreadLocalRandom.current().nextDouble());
    }

    /** {@code random}은 [0, 1) 범위 값을 돌려준다. */
    RealtimeReconnectPolicy(DoubleSupplier random) {
        this.random = random;
    }

    synchronized Decision onFailure(Throwable failure) {
        Throwable cause = failure instanceof CompletionException && failure.getCause() != null
                ? failure.getCause() : failure;
        if (cause instanceof KiwoomWebSocketClient.Failure kiwoom) {
            if (kiwoom.tokenFailure() == KiwoomWebSocketClient.TokenFailure.CREDENTIAL_REJECTED
                    || kiwoom.loginRejection() == KiwoomWebSocketClient.LoginRejection.UNKNOWN) {
                return GIVE_UP;
            }
            if (kiwoom.loginRejection() == KiwoomWebSocketClient.LoginRejection.TOKEN_INVALID) {
                consecutiveTokenInvalid++;
                if (consecutiveTokenInvalid >= MAX_CONSECUTIVE_TOKEN_INVALID) {
                    return GIVE_UP;
                }
                return new Decision(Action.RETRY_WITH_NEW_TOKEN, nextDelay(), kiwoom.rejectedToken());
            }
        }
        return new Decision(Action.RETRY, nextDelay(), null);
    }

    /** 회원 키가 없거나 바뀌었거나 공용 앱키와 같으면 다시 시도해도 소용없다. */
    Decision credentialUnavailable() {
        return GIVE_UP;
    }

    synchronized void authenticated() {
        consecutiveTokenInvalid = 0;
    }

    synchronized void recovered() {
        attempt = 0;
        consecutiveTokenInvalid = 0;
    }

    synchronized int attempt() {
        return attempt;
    }

    private Duration nextDelay() {
        long base = attempt >= 5 ? MAX_MILLIS : Math.min(MAX_MILLIS, BASE_MILLIS << attempt);
        attempt++;
        double spread = 0.5 + 0.5 * Math.min(Math.max(random.getAsDouble(), 0.0), Math.nextDown(1.0));
        return Duration.ofNanos((long) (base * 1_000_000L * spread));
    }
}
