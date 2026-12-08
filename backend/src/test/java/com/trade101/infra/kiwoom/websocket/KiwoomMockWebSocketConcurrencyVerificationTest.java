package com.trade101.infra.kiwoom.websocket;

import static com.trade101.infra.kiwoom.websocket.KiwoomMockWebSocketReport.Status.*;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import java.net.http.HttpClient;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag(KiwoomMockWebSocketEnvironment.TAG)
@Tag("kiwoom-mock-websocket-concurrency")
class KiwoomMockWebSocketConcurrencyVerificationTest {
    private static final Duration OBSERVATION_WINDOW = Duration.ofSeconds(15);

    private enum Combination {
        SAME_CREDENTIAL_SAME_TOKEN, SAME_CREDENTIAL_DISTINCT_TOKEN, DISTINCT_CREDENTIAL
    }

    @Test
    @DisplayName("모의 서버에서 토큰과 자격증명 세 조합의 동시 접속 동작을 확인한다")
    void verify_observesConcurrentConnections_mockEndpoint() throws Exception {
        // given
        var environment = KiwoomMockWebSocketEnvironment.live();
        var report = new KiwoomMockWebSocketReport("concurrency", environment.registeredEgressConfirmed());
        var http = KiwoomMockWebSocketSession.http();
        var tokens = KiwoomMockWebSocketSession.Tokens.live();
        boolean complete = true;

        // when
        try {
            for (Combination combination : Combination.values()) {
                complete &= verifyCombination(combination, environment, report, http, tokens);
            }
        } finally {
            report.print(System.out, complete);
        }

        // then
        assertTrue(complete, "One or more mock concurrency combinations are incomplete.");
    }

    private boolean verifyCombination(Combination combination, KiwoomMockWebSocketEnvironment environment,
            KiwoomMockWebSocketReport report, HttpClient http, KiwoomMockWebSocketSession.Tokens tokens)
            throws InterruptedException {
        report.add("combination=" + combination);
        if (combination == Combination.DISTINCT_CREDENTIAL && environment.secondary() == null) {
            return missing(report, combination, environment.secondaryStatus());
        }

        if (combination != Combination.SAME_CREDENTIAL_SAME_TOKEN && environment.primary() == null) {
            return missing(report, combination, "MISSING_CREDENTIAL_A");
        }

        String firstLabel = report.connection("A", environment.primaryTokenPreparation());
        AccessToken firstToken = tokens.primary(environment, report, firstLabel);
        if (firstToken == null) {
            return missing(report, combination, "FIRST_TOKEN_UNAVAILABLE");
        }

        try (var first = session(http, firstToken, report, firstLabel)) {
            if (first.connect() != OK || first.login() != OK) {
                return missing(report, combination, "FIRST_LOGIN_NOT_CONFIRMED");
            }

            boolean reused = combination == Combination.SAME_CREDENTIAL_SAME_TOKEN;
            boolean usesB = combination == Combination.DISTINCT_CREDENTIAL;
            String secondLabel = report.connection(usesB ? "B" : "A", reused ? "REUSED" : "ISSUED");
            KiwoomCredential secondCredential = usesB ? environment.secondary() : environment.primary();
            AccessToken secondToken = reused ? firstToken : tokens.issue(secondCredential, report, secondLabel);
            String relation = relation(firstToken, secondToken);
            report.add("first=%s second=%s tokenRelationship=%s firstAuthenticatedAfterPreparation=%s".formatted(
                    firstLabel, secondLabel, relation, first.open()));
            if (secondToken == null) {
                return missing(report, combination, "SECOND_TOKEN_UNAVAILABLE");
            }
            if (combination == Combination.SAME_CREDENTIAL_DISTINCT_TOKEN && !"DIFFERENT".equals(relation)) {
                return missing(report, combination, "ISSUER_RETURNED_SAME_TOKEN");
            }

            try (var second = session(http, secondToken, report, secondLabel)) {
                var connect = second.connect();
                var login = connect == OK ? second.login() : NOT_RUN;
                long started = System.nanoTime();
                if (connect == OK && login == OK) {
                    second.awaitTermination(OBSERVATION_WINDOW);
                }
                boolean firstAuthenticated = first.open();
                boolean secondAuthenticated = second.open();
                var firstTerminal = first.terminalStatus();
                var secondTerminal = second.terminalStatus();
                report.add(("combination=%s first=%s second=%s overlap=%s firstAuthenticated=%s "
                        + "secondAuthenticated=%s firstTerminal=%s secondTerminal=%s elapsedMs=%d limitMs=%d")
                        .formatted(combination, firstLabel, secondLabel,
                                overlap(first.openedAt(), first.endedAt(), second.openedAt()), firstAuthenticated,
                                secondAuthenticated, firstTerminal, secondTerminal,
                                KiwoomMockWebSocketSession.elapsed(started), OBSERVATION_WINDOW.toMillis()));
                return observedCombination(connect, login, firstTerminal, secondTerminal);
            }
        }
    }

    static boolean observedCombination(KiwoomMockWebSocketReport.Status connect,
            KiwoomMockWebSocketReport.Status login, KiwoomMockWebSocketReport.Status firstTerminal,
            KiwoomMockWebSocketReport.Status secondTerminal) {
        return (connect.observedServerDecision() || login == OK || login.observedServerDecision())
                && observableTerminal(firstTerminal) && observableTerminal(secondTerminal);
    }

    private static boolean observableTerminal(KiwoomMockWebSocketReport.Status status) {
        return status == NOT_OBSERVED || status.observedServerDecision();
    }

    private boolean missing(KiwoomMockWebSocketReport report, Combination combination, String reason) {
        report.add("combination=%s status=NOT_RUN reason=%s".formatted(combination, reason));
        return false;
    }

    static String relation(AccessToken first, AccessToken second) {
        if (second == null) {
            return "UNKNOWN";
        }
        return first.value().equals(second.value()) ? "SAME" : "DIFFERENT";
    }

    static boolean overlap(Long firstOpened, Long firstEnded, Long secondOpened) {
        return firstOpened != null && secondOpened != null && secondOpened - firstOpened >= 0
                && (firstEnded == null || firstEnded - secondOpened > 0);
    }

    private KiwoomMockWebSocketSession session(HttpClient http, AccessToken token,
            KiwoomMockWebSocketReport report, String label) {
        return new KiwoomMockWebSocketSession(http, KiwoomMockWebSocketSession.SOCKET, token,
                KiwoomMockWebSocketSession.STEP, report, label, message -> { }, observation -> { });
    }
}
