package com.trade101.infra.kiwoom.websocket;

import static com.trade101.infra.kiwoom.websocket.KiwoomMockWebSocketReport.Status.*;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag(KiwoomMockWebSocketEnvironment.TAG)
@Tag("kiwoom-mock-websocket-auth")
class KiwoomMockWebSocketAuthVerificationTest {
    private static final Duration PING_WINDOW = Duration.ofSeconds(90);
    private static final Duration FOLLOW_UP_WINDOW = Duration.ofSeconds(30);

    @Test
    @DisplayName("모의 서버에서 인증 성공·실패와 PING 응답 후 연결 유지를 확인한다")
    void verify_observesLoginAndPing_mockEndpoint() throws Exception {
        // given
        var environment = KiwoomMockWebSocketEnvironment.live();
        var report = new KiwoomMockWebSocketReport("auth", environment.registeredEgressConfirmed());
        var http = KiwoomMockWebSocketSession.http();
        var tokens = KiwoomMockWebSocketSession.Tokens.live();
        String positive = report.connection("A", environment.primaryTokenPreparation());
        boolean positiveVerified = false;
        boolean negativeVerified = false;

        // when
        try {
            var token = tokens.primary(environment, report, positive);
            if (token == null) {
                report.stage(positive, "CONNECT", NOT_RUN, "reason=TOKEN_UNAVAILABLE");
            } else {
                var evidence = new PingEvidence(report, positive);
                try (var session = new KiwoomMockWebSocketSession(http, KiwoomMockWebSocketSession.SOCKET, token,
                        KiwoomMockWebSocketSession.STEP, report, positive, message -> { }, evidence)) {
                    if (session.connect() == OK && session.login() == OK) {
                        positiveVerified = evidence.await();
                    }
                }
            }
            String negative = report.connection("A", "SYNTHETIC_INVALID");
            var invalid = new AccessToken("trade101-intentionally-invalid-mock-token", Instant.now().plusSeconds(60));
            try (var session = new KiwoomMockWebSocketSession(http, KiwoomMockWebSocketSession.SOCKET, invalid,
                    KiwoomMockWebSocketSession.STEP, report, negative, message -> { }, observation -> { })) {
                if (session.connect() == OK) {
                    var result = session.login();
                    negativeVerified = observedNegativeLogin(session, result);
                }
            }
        } finally {
            report.print(System.out, positiveVerified && negativeVerified);
        }

        // then
        assertTrue(positiveVerified && negativeVerified, "Mock login or PING evidence is incomplete.");
    }

    static boolean observedNegativeLogin(KiwoomMockWebSocketSession session, KiwoomMockWebSocketReport.Status result) {
        return result.observedServerDecision() && session.loginFrameSent();
    }

    static final class PingEvidence implements Consumer<KiwoomWebSocketClient.Observation> {
        private final KiwoomMockWebSocketReport report;
        private final String label;
        private final CountDownLatch echo = new CountDownLatch(1);
        private final CountDownLatch followUp = new CountDownLatch(1);
        private final AtomicBoolean sent = new AtomicBoolean();

        PingEvidence(KiwoomMockWebSocketReport report, String label) {
            this.report = report;
            this.label = label;
        }

        @Override
        public void accept(KiwoomWebSocketClient.Observation observation) {
            switch (observation) {
                case PING_RECEIVED -> {
                    report.stage(label, "PING_RECEIVED", OK, "");
                    markFollowUp();
                }
                case PING_SENT -> {
                    report.stage(label, "PING_ECHO", OK, "");
                    sent.set(true);
                    echo.countDown();
                }
                case PING_SEND_FAILED -> {
                    report.stage(label, "PING_ECHO", FAILED, "");
                    echo.countDown();
                }
                case SERVER_MESSAGE -> markFollowUp();
                default -> { }
            }
        }

        private void markFollowUp() {
            if (sent.get() && followUp.getCount() > 0) {
                report.stage(label, "POST_PING_SERVER_MESSAGE", OK, "");
                followUp.countDown();
            }
        }

        boolean await() throws InterruptedException {
            return await(PING_WINDOW, FOLLOW_UP_WINDOW);
        }

        boolean await(Duration pingWindow, Duration followUpWindow) throws InterruptedException {
            long started = System.nanoTime();
            if (!echo.await(pingWindow.toMillis(), TimeUnit.MILLISECONDS) || !sent.get()) {
                report.stage(label, "PING_ECHO", NOT_OBSERVED, details(started, pingWindow));
                return false;
            }
            started = System.nanoTime();
            boolean observed = followUp.await(followUpWindow.toMillis(), TimeUnit.MILLISECONDS);
            report.stage(label, "POST_PING_WAIT", observed ? OK : NOT_OBSERVED, details(started, followUpWindow));
            return observed;
        }

        private static String details(long started, Duration limit) {
            return "elapsedMs=" + KiwoomMockWebSocketSession.elapsed(started) + " limitMs=" + limit.toMillis();
        }
    }
}
