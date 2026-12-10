package com.trade101.infra.kiwoom.websocket;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 2026-12-09에 관찰한 등록 거절·요청 횟수 동작이 그대로인지 실제 모의 서버에서 다시 확인한다.
 * 가짜 서버({@code KiwoomFakeRealtimeServer})의 전제이므로 결과가 다르면 가짜 서버와 운영 상한을 다시 검토한다.
 * 클라이언트는 응답 코드를 분류로만 돌려주므로 원본 응답 코드를 보려고 WebSocket을 직접 쓴다.
 * 보고서에는 응답 코드만 남기고 토큰·키·return_msg는 남기지 않는다.
 */
@Tag(KiwoomMockWebSocketEnvironment.TAG)
@Tag("kiwoom-mock-websocket-registration")
class KiwoomMockWebSocketRegistrationVerificationTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final Duration RESPONSE = Duration.ofSeconds(10);
    // 앱키별 1초 5건 제한을 피하려고 사례 사이에는 1초보다 길게 쉰다.
    private static final long PAUSE_MILLIS = 1_200;

    private record Case(String name, String expected) {}

    @Test
    @DisplayName("모의 서버에서 등록 거절 코드와 앱키별 요청 횟수 제한을 다시 확인한다")
    void verify_observesRegistrationLimits_mockEndpoint() throws Exception {
        // given
        var environment = KiwoomMockWebSocketEnvironment.live();
        var report = new KiwoomMockWebSocketReport("registration", environment.registeredEgressConfirmed());
        var tokens = KiwoomMockWebSocketSession.Tokens.live();
        String label = report.connection("A", environment.primaryTokenPreparation());
        AccessToken token = tokens.primary(environment, report, label);
        List<Boolean> matched = new ArrayList<>();

        // when
        try {
            if (token == null) {
                report.add("status=NOT_RUN reason=TOKEN_UNAVAILABLE");
                matched.add(false);
            } else {
                observe(token, report, matched);
            }
        } finally {
            report.print(System.out, !matched.contains(false));
        }

        // then
        assertTrue(!matched.isEmpty() && !matched.contains(false),
                "Mock registration responses differ from the 2026-12-09 observations.");
    }

    private void observe(AccessToken token, KiwoomMockWebSocketReport report, List<Boolean> matched)
            throws Exception {
        var http = KiwoomMockWebSocketSession.http();
        try (var socket = RawSocket.login(http, token)) {
            record(report, matched, new Case("loginReturnCode", "0"), socket.loginCode);

            record(report, matched, new Case("unknownSymbolRegistered", "0"),
                    socket.request(reg("2", "1", symbols(990_000, 1), "0B")));
            pause();

            // 같은 앱키로 1초 안에 REG 6건을 보내면 6번째가 거절된다.
            String sixth = null;
            for (int index = 0; index < 6; index++) {
                sixth = socket.request(reg("2", "1", symbols(990_100 + index, 1), "0B"));
            }
            record(report, matched, new Case("sixthRegistrationWithinSecond", "105110"), sixth);
            pause();
            // 다음 200종목 사례가 연결 전체 한도에 걸리지 않도록 그룹 2를 비운다.
            var registered = new ArrayList<>(symbols(990_000, 1));
            registered.addAll(symbols(990_100, 5));
            record(report, matched, new Case("removeRegisteredSymbols", "0"),
                    socket.request(remove("2", registered, "0B")));
            pause();
            record(report, matched, new Case("removeUnknownGroup", "305003"),
                    socket.request(remove("8", symbols(990_000, 1), "0B")));
            pause();

            record(report, matched, new Case("groupOver200Symbols", "105118"),
                    socket.request(reg("3", "0", symbols(991_000, 201), "0B")));
            pause();
            record(report, matched, new Case("group200Symbols", "0"),
                    socket.request(reg("3", "0", symbols(991_000, 200), "0B")));
            pause();
            record(report, matched, new Case("connectionOver200Symbols", "105115"),
                    socket.request(reg("4", "0", symbols(992_000, 1), "0B")));
            pause();
            record(report, matched, new Case("accountTypesNotCounted", "0"),
                    socket.request(reg("5", "0", List.of(""), "00", "04")));
            pause();

            try (var replacement = RawSocket.login(http, token)) {
                record(report, matched, new Case("replacementLoginReturnCode", "0"), replacement.loginCode);
                record(report, matched, new Case("previousConnectionCloseCode", "1000"), socket.awaitClose());
            }
        }
    }

    private static void record(KiwoomMockWebSocketReport report, List<Boolean> matched, Case observed,
            String actual) {
        boolean same = observed.expected().equals(actual);
        matched.add(same);
        report.add("case=%s returnCode=%s expected=%s matched=%s".formatted(observed.name(),
                actual == null ? "NONE" : actual, observed.expected(), same));
    }

    private static void pause() throws InterruptedException {
        Thread.sleep(PAUSE_MILLIS);
    }

    private static List<String> symbols(int first, int count) {
        return IntStream.range(first, first + count).mapToObj(code -> String.format("%06d", code)).toList();
    }

    private static String reg(String group, String refresh, List<String> items, String... types) {
        ObjectNode message = JSON.createObjectNode().put("trnm", "REG").put("grp_no", group).put("refresh", refresh);
        data(message, items, types);
        return message.toString();
    }

    private static String remove(String group, List<String> items, String... types) {
        ObjectNode message = JSON.createObjectNode().put("trnm", "REMOVE").put("grp_no", group);
        data(message, items, types);
        return message.toString();
    }

    private static void data(ObjectNode message, List<String> items, String... types) {
        ObjectNode entry = message.putArray("data").addObject();
        ArrayNode item = entry.putArray("item");
        items.forEach(item::add);
        ArrayNode type = entry.putArray("type");
        List.of(types).forEach(type::add);
    }

    private static final class RawSocket implements WebSocket.Listener, AutoCloseable {
        private final LinkedBlockingQueue<JsonNode> responses = new LinkedBlockingQueue<>();
        private final CompletableFuture<Integer> closed = new CompletableFuture<>();
        private final StringBuilder partial = new StringBuilder();
        private WebSocket socket;
        private String loginCode;

        static RawSocket login(HttpClient http, AccessToken token) throws Exception {
            var raw = new RawSocket();
            raw.socket = http.newWebSocketBuilder()
                    .buildAsync(KiwoomMockWebSocketSession.SOCKET, raw).get(RESPONSE.toMillis(), TimeUnit.MILLISECONDS);
            raw.loginCode = raw.request(JSON.createObjectNode().put("trnm", "LOGIN").put("token", token.value())
                    .toString());
            return raw;
        }

        /** 응답의 return_code만 돌려준다. 응답이 없으면 {@code null}이다. */
        String request(String message) throws Exception {
            socket.sendText(message, true).get(RESPONSE.toMillis(), TimeUnit.MILLISECONDS);
            JsonNode response = responses.poll(RESPONSE.toMillis(), TimeUnit.MILLISECONDS);
            return response == null ? null : response.path("return_code").asText();
        }

        String awaitClose() throws Exception {
            try {
                return String.valueOf(closed.get(RESPONSE.toMillis(), TimeUnit.MILLISECONDS));
            } catch (java.util.concurrent.TimeoutException notClosed) {
                return null;
            }
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                JsonNode message = JSON.readTree(partial.toString());
                partial.setLength(0);
                String operation = message.path("trnm").asText();
                if ("PING".equals(operation)) {
                    webSocket.sendText(message.toString(), true);
                } else if (!"REAL".equals(operation)) {
                    responses.add(message);
                }
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            closed.complete(statusCode);
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            closed.complete(-1);
        }

        @Override
        public void close() {
            socket.abort();
        }
    }
}
