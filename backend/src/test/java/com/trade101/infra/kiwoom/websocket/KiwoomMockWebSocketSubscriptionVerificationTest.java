package com.trade101.infra.kiwoom.websocket;

import static com.trade101.infra.kiwoom.websocket.KiwoomMockWebSocketReport.Status.*;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

@Tag(KiwoomMockWebSocketEnvironment.TAG)
@Tag("kiwoom-mock-websocket-subscriptions")
class KiwoomMockWebSocketSubscriptionVerificationTest {
    private static final Duration REAL_WINDOW = Duration.ofSeconds(60);
    private static final Duration AFTER_REMOVE_WINDOW = Duration.ofSeconds(2);

    @Test
    @DisplayName("모의 서버에서 세 TR의 등록·해제와 REAL 수신을 각각 확인한다")
    void verify_observesSubscriptionResponsesAndReal_mockEndpoint() throws Exception {
        // given
        var environment = KiwoomMockWebSocketEnvironment.live();
        var report = new KiwoomMockWebSocketReport("subscriptions", environment.registeredEgressConfirmed());
        var http = KiwoomMockWebSocketSession.http();
        var tokens = KiwoomMockWebSocketSession.Tokens.live();
        boolean complete = true;

        // when
        try {
            AccessToken token = null;
            boolean tokenAttempted = false;
            for (String type : List.of("0B", "00", "04")) {
                String label = report.connection("A", environment.primaryTokenPreparation());
                if (type.equals("0B") && environment.symbol().isEmpty()) {
                    report.stage(label, "REG", NOT_RUN, "type=0B reason=MISSING_OR_INVALID_SYMBOL");
                    report.stage(label, "REAL", NOT_RUN, "type=0B reason=REG_NOT_ATTEMPTED");
                    report.stage(label, "REMOVE", NOT_RUN, "type=0B reason=REG_NOT_ATTEMPTED");
                    complete = false;
                    continue;
                }
                if (!tokenAttempted) {
                    token = tokens.primary(environment, report, label);
                    tokenAttempted = true;
                }
                String item = type.equals("0B") ? environment.symbol() : "";
                complete &= verifyType(http, token, report, label, type, item);
            }
        } finally {
            report.print(System.out, complete);
        }

        // then
        assertTrue(complete, "Required mock REG or REMOVE responses are incomplete.");
    }

    private boolean verifyType(HttpClient http, AccessToken token, KiwoomMockWebSocketReport report,
            String label, String type, String item) throws InterruptedException {
        report.add("session=%s type=%s item=%s".formatted(label, type, item.isEmpty() ? "EMPTY" : item));
        if (token == null) {
            unregistered(report, label, type, "TOKEN_UNAVAILABLE");
            return false;
        }

        var evidence = new SubscriptionEvidence(type, item);
        try (var session = new KiwoomMockWebSocketSession(http, KiwoomMockWebSocketSession.SOCKET, token,
                KiwoomMockWebSocketSession.STEP, report, label, evidence::real, evidence::observe)) {
            if (session.connect() != OK || session.login() != OK) {
                unregistered(report, label, type, "NOT_AUTHENTICATED");
                return false;
            }
            var client = session.client();
            var registered = session.observe("REG", client.register("1", "1", List.of(item), List.of(type)));
            if (registered != OK) {
                unregistered(report, label, type, "REG_NOT_CONFIRMED");
                return false;
            }

            long started = System.nanoTime();
            session.awaitTermination(REAL_WINDOW);
            long waited = KiwoomMockWebSocketSession.elapsed(started);
            var removed = session.observe("REMOVE", client.remove("1", List.of(item), List.of(type)));
            int count = evidence.activeCount();
            report.stage(label, "REAL", count == 0 ? NOT_OBSERVED : OK,
                    ("type=%s matching=%d firstAt=%s elapsedMs=%d limitMs=%d eventSource=%s reason=%s")
                            .formatted(type, count, evidence.firstAt(), waited, REAL_WINDOW.toMillis(),
                                    type.equals("0B") ? "MARKET_ACTIVITY" : "MOCK_ACCOUNT_ACTIVITY",
                                    count == 0 ? "NO_MATCHING_EVENT_IN_OBSERVED_WINDOW" : "MATCHED"));

            if (removed == OK) {
                session.awaitTermination(AFTER_REMOVE_WINDOW);
                report.add("session=%s type=%s matchingAfterRemove=%d limitMs=%d".formatted(
                        label, type, evidence.removedCount(), AFTER_REMOVE_WINDOW.toMillis()));
            }
            return removed == OK;
        }
    }

    private static void unregistered(KiwoomMockWebSocketReport report, String label, String type, String reason) {
        if (!"REG_NOT_CONFIRMED".equals(reason)) {
            report.stage(label, "REG", NOT_RUN, "type=" + type + " reason=" + reason);
        }
        report.stage(label, "REAL", NOT_RUN, "type=" + type + " reason=" + reason);
        report.stage(label, "REMOVE", NOT_RUN, "type=" + type + " reason=" + reason);
    }

    static final class SubscriptionEvidence {
        private enum State {
            WAITING, ACTIVE, REMOVED
        }

        private final String type;
        private final String item;
        private State state = State.WAITING;
        private Instant firstAt;
        private int activeCount;
        private int removedCount;

        SubscriptionEvidence(String type, String item) {
            this.type = type;
            this.item = item;
        }

        synchronized void observe(KiwoomWebSocketClient.Observation observation) {
            if (observation == KiwoomWebSocketClient.Observation.REGISTERED) {
                state = State.ACTIVE;
            } else if (observation == KiwoomWebSocketClient.Observation.REMOVED) {
                state = State.REMOVED;
            }
        }

        synchronized void real(JsonNode message) {
            JsonNode entries = message.path("data");
            if (!entries.isArray()) {
                return;
            }
            for (JsonNode entry : entries.values()) {
                if (!type.equals(entry.path("type").stringValue(""))
                        || ("0B".equals(type) && !item.equals(entry.path("item").stringValue("")))) {
                    continue;
                }
                if (state == State.ACTIVE) {
                    if (firstAt == null) {
                        firstAt = Instant.now();
                    }
                    activeCount++;
                } else if (state == State.REMOVED) {
                    removedCount++;
                }
            }
        }

        synchronized int activeCount() {
            return activeCount;
        }

        synchronized int removedCount() {
            return removedCount;
        }

        synchronized Instant firstAt() {
            return firstAt;
        }
    }
}
