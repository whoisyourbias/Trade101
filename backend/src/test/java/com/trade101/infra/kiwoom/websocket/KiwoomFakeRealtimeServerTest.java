package com.trade101.infra.kiwoom.websocket;

import com.trade101.infra.kiwoom.support.KiwoomFakeRealtimeServer;
import com.trade101.infra.kiwoom.support.ManualScheduler;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class KiwoomFakeRealtimeServerTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final String APP_KEY = "member-1";

    private final ManualScheduler scheduler = new ManualScheduler();
    private final List<Client> clients = new ArrayList<>();
    private KiwoomFakeRealtimeServer server;

    @BeforeEach
    void setUp() throws Exception {
        server = new KiwoomFakeRealtimeServer(scheduler);
    }

    @AfterEach
    void tearDown() throws Exception {
        clients.forEach(Client::abort);
        server.close();
    }

    @Test
    @DisplayName("없는 종목을 등록해도 성공으로 응답한다")
    void register_acceptsUnknownStock_stockDoesNotExist() throws Exception {
        // given
        var client = login(APP_KEY);

        // when
        String code = client.request(reg("1", "0", List.of("999999"), "0B"));

        // then
        assertEquals("0", code);
        assertEquals(1, server.registeredStocks(APP_KEY));
    }

    @Test
    @DisplayName("같은 앱키의 REG가 1초에 5건을 넘으면 105110으로 거절하고 1초 뒤 다시 받는다")
    void register_rejectsSixthRequest_moreThanFivePerSecond() throws Exception {
        // given
        var client = login(APP_KEY);
        for (int index = 0; index < 5; index++) {
            assertEquals("0", client.request(reg("1", "1", List.of("00593" + index), "0B")));
        }

        // when
        String sixth = client.request(reg("1", "1", List.of("005939"), "0B"));
        scheduler.advance(Duration.ofSeconds(1));
        String afterWindow = client.request(reg("1", "1", List.of("005939"), "0B"));

        // then
        assertEquals(KiwoomFakeRealtimeServer.RATE_EXCEEDED, sixth);
        assertEquals("0", afterWindow);
    }

    @Test
    @DisplayName("REG와 REMOVE는 1초 5건을 따로 센다")
    void remove_countsSeparatelyFromRegister_registerLimitReached() throws Exception {
        // given
        var client = login(APP_KEY);
        for (int index = 0; index < 5; index++) {
            client.request(reg("1", "1", List.of("00593" + index), "0B"));
        }

        // when
        String code = client.request(remove("1", List.of("005930"), "0B"));

        // then
        assertEquals("0", code);
    }

    @Test
    @DisplayName("연결을 바꿔도 같은 앱키의 요청 횟수는 이어서 센다")
    void register_keepsCountingAcrossConnections_sameAppKeyReconnects() throws Exception {
        // given
        var first = login(APP_KEY);
        for (int index = 0; index < 5; index++) {
            first.request(reg("1", "1", List.of("00593" + index), "0B"));
        }

        // when
        var second = login(APP_KEY);
        String code = second.request(reg("1", "1", List.of("005930"), "0B"));

        // then
        assertEquals(KiwoomFakeRealtimeServer.RATE_EXCEEDED, code);
    }

    @Test
    @DisplayName("한 그룹만으로 200종목을 넘기면 묶음 전체를 105118로 거절한다")
    void register_rejectsWholeBatchWith105118_singleGroupExceedsLimit() throws Exception {
        // given
        var client = login(APP_KEY);

        // when
        String code = client.request(reg("1", "1", stocks(0, 201), "0B"));

        // then
        assertEquals(KiwoomFakeRealtimeServer.GROUP_STOCK_LIMIT, code);
        assertEquals(0, server.registeredStocks(APP_KEY));
    }

    @Test
    @DisplayName("그룹을 합쳐 200종목을 넘기면 묶음 전체를 105115로 거절한다")
    void register_rejectsWholeBatchWith105115_groupsTogetherExceedLimit() throws Exception {
        // given
        var client = login(APP_KEY);
        assertEquals("0", client.request(reg("1", "1", stocks(0, 150), "0B")));

        // when
        String code = client.request(reg("2", "1", stocks(150, 51), "0B"));

        // then
        assertEquals(KiwoomFakeRealtimeServer.CONNECTION_STOCK_LIMIT, code);
        assertEquals(150, server.registeredStocks(APP_KEY));
    }

    @Test
    @DisplayName("종목 한도를 작게 지정하면 그 한도를 넘는 묶음을 105118·105115로 거절한다")
    void register_appliesConfiguredLimit_smallStockLimit() throws Exception {
        // given
        server.close();
        server = new KiwoomFakeRealtimeServer(scheduler, 3);
        var client = login(APP_KEY);
        assertEquals("0", client.request(reg("1", "1", stocks(0, 3), "0B")));

        // when
        String sameGroup = client.request(reg("1", "1", stocks(3, 1), "0B"));
        String otherGroup = client.request(reg("2", "1", stocks(3, 1), "0B"));

        // then
        assertEquals(KiwoomFakeRealtimeServer.GROUP_STOCK_LIMIT, sameGroup);
        assertEquals(KiwoomFakeRealtimeServer.CONNECTION_STOCK_LIMIT, otherGroup);
        assertEquals(3, server.registeredStocks(APP_KEY));
    }

    @Test
    @DisplayName("계좌 이벤트 00·04는 종목 수에 들어가지 않는다")
    void register_excludesAccountTypes_accountEventsRegistered() throws Exception {
        // given
        var client = login(APP_KEY);
        assertEquals("0", client.request(reg("1", "1", stocks(0, 200), "0B")));

        // when
        String code = client.request(reg("2", "1", List.of(""), "00", "04"));

        // then
        assertEquals("0", code);
        assertEquals(200, server.registeredStocks(APP_KEY));
        assertTrue(server.registeredTypes(APP_KEY).containsAll(List.of("00", "04")));
    }

    @Test
    @DisplayName("같은 종목을 여러 타입으로 등록해도 1종목으로 센다")
    void register_countsStockOnce_sameStockWithSeveralTypes() throws Exception {
        // given
        var client = login(APP_KEY);

        // when
        client.request(reg("1", "1", List.of("005930"), "0B", "0D"));

        // then
        assertEquals(1, server.registeredStocks(APP_KEY));
    }

    @Test
    @DisplayName("해제한 종목 수만큼 다시 등록할 수 있다")
    void remove_returnsCapacity_stocksRemoved() throws Exception {
        // given
        var client = login(APP_KEY);
        client.request(reg("1", "1", stocks(0, 200), "0B"));

        // when
        String removed = client.request(remove("1", stocks(0, 10), "0B"));
        String added = client.request(reg("1", "1", stocks(200, 10), "0B"));

        // then
        assertEquals("0", removed);
        assertEquals("0", added);
        assertEquals(200, server.registeredStocks(APP_KEY));
    }

    @Test
    @DisplayName("등록하지 않은 그룹을 REMOVE하면 305003으로 응답한다")
    void remove_returns305003_groupNotRegistered() throws Exception {
        // given
        var client = login(APP_KEY);

        // when
        String code = client.request(remove("9", List.of("005930"), "0B"));

        // then
        assertEquals(KiwoomFakeRealtimeServer.GROUP_NOT_FOUND, code);
    }

    @Test
    @DisplayName("같은 앱키로 새 연결이 인증되면 이전 연결을 1000으로 닫는다")
    void login_closesPreviousConnectionWith1000_sameAppKeyAuthenticates() throws Exception {
        // given
        var first = login(APP_KEY);

        // when
        login(APP_KEY);

        // then
        assertEquals(1000, first.awaitClose());
        assertEquals(1, server.openConnections(APP_KEY));
        assertEquals(2, server.openedConnections(APP_KEY));
    }

    @Test
    @DisplayName("지정한 LOGIN 거절 코드를 한 번 돌려준다")
    void login_returnsConfiguredRejection_rejectionScheduled() throws Exception {
        // given
        server.rejectNextLogin("8005");
        var client = connect();

        // when
        String rejected = client.request(loginMessage(APP_KEY));
        String accepted = client.request(loginMessage(APP_KEY));

        // then
        assertEquals("8005", rejected);
        assertEquals("0", accepted);
    }

    @Test
    @DisplayName("지연한 응답은 테스트 시계를 앞당겨야 도착하고 무시한 응답은 오지 않는다")
    void respond_followsTestClock_responseDelayedOrIgnored() throws Exception {
        // given
        var client = login(APP_KEY);
        server.delayNextResponse("REG", Duration.ofSeconds(3));
        server.ignoreNextResponse("REG");

        // when
        client.send(reg("1", "1", List.of("005930"), "0B"));
        server.awaitCommand("REG");
        JsonNode beforeAdvance = client.poll(Duration.ofMillis(200));
        scheduler.advance(Duration.ofSeconds(3));
        JsonNode afterAdvance = client.poll(Duration.ofSeconds(4));
        client.send(reg("1", "1", List.of("000660"), "0B"));
        server.awaitCommand("REG");
        JsonNode ignored = client.poll(Duration.ofMillis(200));

        // then
        assertNull(beforeAdvance);
        assertEquals("0", afterAdvance.path("return_code").asText());
        assertNull(ignored);
    }

    @Test
    @DisplayName("비정상 단절은 종료 프레임 없이 연결을 끊는다")
    void dropAbruptly_endsWithoutCloseFrame_testForcesDrop() throws Exception {
        // given
        var client = login(APP_KEY);

        // when
        server.dropAbruptly(APP_KEY);

        // then
        // 종료 프레임 없이 끊기면 클라이언트는 1006(비정상 종료)으로 본다.
        assertEquals(1006, client.awaitClose());
    }

    @Test
    @DisplayName("정상 종료는 1000으로 닫는다")
    void closeNormally_closesWith1000_testForcesClose() throws Exception {
        // given
        var client = login(APP_KEY);

        // when
        server.closeNormally(APP_KEY);

        // then
        assertEquals(1000, client.awaitClose());
    }

    @Test
    @DisplayName("REAL 프레임을 해당 앱키 연결로 보낸다")
    void sendReal_deliversFrame_connectionOpen() throws Exception {
        // given
        var client = login(APP_KEY);

        // when
        server.sendReal(APP_KEY, "{\"trnm\":\"REAL\",\"data\":[]}");

        // then
        assertEquals("REAL", client.poll(Duration.ofSeconds(4)).path("trnm").asText());
    }

    private Client login(String appKey) throws Exception {
        var client = connect();
        assertEquals("0", client.request(loginMessage(appKey)));
        return client;
    }

    private Client connect() throws Exception {
        var client = new Client();
        client.socket = HttpClient.newHttpClient().newWebSocketBuilder()
                .buildAsync(server.uri(), client).get(4, TimeUnit.SECONDS);
        clients.add(client);
        return client;
    }

    private static String loginMessage(String appKey) {
        return JSON.createObjectNode().put("trnm", "LOGIN")
                .put("token", KiwoomFakeRealtimeServer.token(appKey)).toString();
    }

    private static String reg(String group, String refresh, List<String> items, String... types) {
        return subscription("REG", group, refresh, items, types);
    }

    private static String remove(String group, List<String> items, String... types) {
        return subscription("REMOVE", group, null, items, types);
    }

    private static String subscription(String operation, String group, String refresh, List<String> items,
            String... types) {
        var body = JSON.createObjectNode().put("trnm", operation).put("grp_no", group);
        if (refresh != null) {
            body.put("refresh", refresh);
        }
        var data = body.putArray("data").addObject();
        items.forEach(data.putArray("item")::add);
        var typeArray = data.putArray("type");
        List.of(types).forEach(typeArray::add);
        return body.toString();
    }

    private static List<String> stocks(int from, int count) {
        return IntStream.range(from, from + count).mapToObj(index -> String.format("%06d", index)).toList();
    }

    private static final class Client implements WebSocket.Listener {
        private final LinkedBlockingQueue<JsonNode> messages = new LinkedBlockingQueue<>();
        private final CompletableFuture<Integer> closed = new CompletableFuture<>();
        private final StringBuilder partial = new StringBuilder();
        private WebSocket socket;

        void send(String message) {
            socket.sendText(message, true).join();
        }

        String request(String message) throws InterruptedException {
            send(message);
            JsonNode response = poll(Duration.ofSeconds(4));
            assertNotNull(response, "응답이 오지 않았습니다.");
            return response.path("return_code").asText();
        }

        JsonNode poll(Duration timeout) throws InterruptedException {
            return messages.poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
        }

        int awaitClose() throws Exception {
            return closed.get(4, TimeUnit.SECONDS);
        }

        void abort() {
            if (socket != null) {
                socket.abort();
            }
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                messages.add(JSON.readTree(partial.toString()));
                partial.setLength(0);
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
    }
}
