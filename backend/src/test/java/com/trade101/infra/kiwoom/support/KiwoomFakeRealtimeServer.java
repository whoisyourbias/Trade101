package com.trade101.infra.kiwoom.support;

import java.io.IOException;
import java.lang.reflect.Field;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okhttp3.internal.ws.RealWebSocket;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 2026-12-09 키움 모의투자 서버 관찰대로 응답하는 가짜 실시간 서버.
 * 테스트가 응답 코드를 정하지 않아도 등록 한도·요청 횟수·연결 교체가 관찰과 같게 동작한다.
 * 앱키는 LOGIN 토큰으로 구분한다({@link #token(String)}).
 */
public final class KiwoomFakeRealtimeServer implements AutoCloseable {
    public static final int RATE_LIMIT = 5;
    public static final int STOCK_LIMIT = 200;
    public static final String RATE_EXCEEDED = "105110";
    public static final String GROUP_STOCK_LIMIT = "105118";
    public static final String CONNECTION_STOCK_LIMIT = "105115";
    public static final String GROUP_NOT_FOUND = "305003";
    // 계좌 이벤트 타입은 종목 수 한도에 들어가지 않는다(관찰).
    private static final Set<String> ACCOUNT_TYPES = Set.of("00", "04");
    private static final String TOKEN_SUFFIX = "-test-token";
    private static final JsonMapper JSON = new JsonMapper();

    public record Command(String appKey, int connection, String operation, JsonNode body, long receivedAt) {}

    private record ResponseTarget(String appKey, String operation) {}

    private final ManualScheduler scheduler;
    private final int stockLimit;
    private final MockWebServer server = new MockWebServer();
    private final Object lock = new Object();
    private final List<Connection> connections = new ArrayList<>();
    private final Map<String, Deque<Long>> requestTimes = new HashMap<>();
    private final Deque<String> loginRejections = new ArrayDeque<>();
    private final Map<String, Deque<String>> requestRejections = new HashMap<>();
    private volatile String rejectionMessage = "fake rejection";
    private final Map<ResponseTarget, Deque<Consumer<Runnable>>> responseActions = new HashMap<>();
    private final List<Command> received = new CopyOnWriteArrayList<>();
    private final List<String> responseCodes = new CopyOnWriteArrayList<>();
    private final LinkedBlockingQueue<Command> unread = new LinkedBlockingQueue<>();

    public KiwoomFakeRealtimeServer(ManualScheduler scheduler) throws Exception {
        this(scheduler, STOCK_LIMIT);
    }

    /** 서버의 한도 판정이 키움보다 먼저 막는지 확인하려고 키움 종목 한도를 작게 바꾼다. */
    public KiwoomFakeRealtimeServer(ManualScheduler scheduler, int stockLimit) throws Exception {
        this.scheduler = scheduler;
        this.stockLimit = stockLimit;
        server.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                return new MockResponse().withWebSocketUpgrade(new Listener());
            }
        });
        server.start();
    }

    public static String token(String appKey) {
        return appKey + TOKEN_SUFFIX;
    }

    public URI uri() {
        return URI.create(server.url("/api/dostk/websocket").toString().replace("http:", "ws:"));
    }

    /** 다음 LOGIN 한 건을 주어진 코드로 거절한다. 여러 번 부르면 차례로 쓴다. */
    public void rejectNextLogin(String returnCode) {
        synchronized (lock) {
            loginRejections.add(returnCode);
        }
    }

    /**
     * 주어진 명령(REG·REMOVE)의 다음 요청 한 건을 지정한 코드로 거절한다. 관찰된 거절 사례가 없는
     * 상황(예: 계좌 구독 거절)을 만들 때만 쓴다. 거절한 요청은 등록 상태와 요청 횟수를 바꾸지 않는다.
     */
    public void rejectNextRequest(String operation, String returnCode) {
        synchronized (lock) {
            requestRejections.computeIfAbsent(operation, key -> new ArrayDeque<>()).add(returnCode);
        }
    }

    /** 거절 응답의 return_msg를 바꾼다. 키움 원문이 로그로 새지 않는지 확인할 때 쓴다. */
    public void rejectionMessage(String message) {
        rejectionMessage = message;
    }

    /** 주어진 명령(LOGIN·REG·REMOVE)의 다음 응답 한 건을 테스트 시계 기준으로 지연한다. */
    public void delayNextResponse(String operation, Duration delay) {
        onNextResponse(new ResponseTarget(null, operation), send -> {
            if (delay.isZero()) {
                send.run();
            } else if (!delay.isNegative()) {
                scheduler.schedule(send, delay.toNanos(), TimeUnit.NANOSECONDS);
            }
        });
    }

    /** 주어진 명령의 다음 응답 한 건을 보내지 않는다. */
    public void ignoreNextResponse(String operation) {
        onNextResponse(new ResponseTarget(null, operation), send -> {});
    }

    /** 응답할 명령을 받은 뒤, 테스트가 전송 시점을 직접 정하도록 한다. */
    public CompletableFuture<Runnable> holdNextResponse(String appKey, String operation) {
        var held = new CompletableFuture<Runnable>();
        onNextResponse(new ResponseTarget(appKey, operation), held::complete);
        return held;
    }

    private void onNextResponse(ResponseTarget target, Consumer<Runnable> action) {
        synchronized (lock) {
            responseActions.computeIfAbsent(target, ignored -> new ArrayDeque<>()).add(action);
        }
    }

    /** 앱키의 열린 연결을 정상(1000) 종료한다. */
    public void closeNormally(String appKey) {
        live(appKey).forEach(Connection::closeNormally);
    }

    /** 앱키의 열린 연결을 종료 프레임 없이 끊는다. */
    public void dropAbruptly(String appKey) {
        live(appKey).forEach(KiwoomFakeRealtimeServer::closeTransport);
    }

    // MockWebServer 쪽 소켓은 cancel()을 지원하지 않고, 읽기 루프가 끝나야 TCP를 닫는다.
    // 소켓 입력 스트림을 닫으면 종료 프레임 없이 TCP 연결이 끊긴다.
    private static void closeTransport(Connection connection) {
        connection.open = false;
        try {
            Field field = RealWebSocket.class.getDeclaredField("streams");
            field.setAccessible(true);
            var streams = (RealWebSocket.Streams) field.get(connection.socket);
            if (streams != null) {
                streams.getSource().close();
            }
        } catch (ReflectiveOperationException | IOException exception) {
            throw new IllegalStateException("Could not drop fake Kiwoom connection", exception);
        }
    }

    public void sendReal(String appKey, String message) {
        var targets = live(appKey);
        if (targets.isEmpty()) {
            throw new AssertionError("No open connection for " + appKey);
        }
        targets.forEach(connection -> connection.socket.send(message));
    }

    public int openConnections(String appKey) {
        return live(appKey).size();
    }

    public int openedConnections(String appKey) {
        synchronized (lock) {
            return (int) connections.stream().filter(connection -> appKey.equals(connection.appKey)).count();
        }
    }

    /** 앱키의 열린 연결에 등록된 종목 수. 같은 종목을 여러 타입으로 등록해도 1종목이다. */
    public int registeredStocks(String appKey) {
        synchronized (lock) {
            return live(appKey).stream().mapToInt(Connection::stockCount).sum();
        }
    }

    public Set<String> registeredTypes(String appKey) {
        synchronized (lock) {
            Set<String> types = new LinkedHashSet<>();
            live(appKey).forEach(connection -> connection.groups.values()
                    .forEach(group -> types.addAll(group.keySet())));
            return types;
        }
    }

    public List<Command> commands() {
        return List.copyOf(received);
    }

    /** LOGIN·REG·REMOVE에 보낸 return_code를 받은 순서대로 돌려준다. */
    public List<String> responseCodes() {
        return List.copyOf(responseCodes);
    }

    /** 아직 읽지 않은 명령 가운데 조건에 맞는 첫 명령을 기다린다. 앞선 다른 명령은 버린다. */
    public Command awaitCommand(Predicate<Command> condition, Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            long left = deadline - System.nanoTime();
            var command = left <= 0 ? null : unread.poll(left, TimeUnit.NANOSECONDS);
            if (command == null) {
                throw new AssertionError("Expected Kiwoom command was not received");
            }
            if (condition.test(command)) {
                return command;
            }
        }
    }

    public Command awaitCommand(String operation) throws InterruptedException {
        return awaitCommand(command -> operation.equals(command.operation()), Duration.ofSeconds(4));
    }

    private List<Connection> live(String appKey) {
        synchronized (lock) {
            return connections.stream()
                    .filter(connection -> connection.open && appKey.equals(connection.appKey))
                    .toList();
        }
    }

    private void respond(Connection connection, String operation, String code) {
        String body = JSON.createObjectNode()
                .put("trnm", operation)
                .put("return_code", Integer.parseInt(code))
                .put("return_msg", "0".equals(code) ? "정상" : rejectionMessage)
                .toString();
        Consumer<Runnable> action;
        synchronized (lock) {
            action = pollResponseAction(new ResponseTarget(connection.appKey, operation));
            if (action == null) {
                action = pollResponseAction(new ResponseTarget(null, operation));
            }
        }
        if (action == null) {
            connection.socket.send(body);
        } else {
            action.accept(() -> connection.socket.send(body));
        }
    }

    private Consumer<Runnable> pollResponseAction(ResponseTarget target) {
        var actions = responseActions.get(target);
        return actions == null ? null : actions.poll();
    }

    private String login(Connection connection, JsonNode message) {
        String token = message.path("token").asText();
        String appKey = token.endsWith(TOKEN_SUFFIX) ? token.substring(0, token.length() - TOKEN_SUFFIX.length()) : token;
        List<Connection> replaced;
        synchronized (lock) {
            connection.appKey = appKey;
            String rejection = loginRejections.poll();
            if (rejection != null) {
                return rejection;
            }
            connection.authenticated = true;
            replaced = connections.stream()
                    .filter(other -> other != connection && other.open && appKey.equals(other.appKey))
                    .toList();
        }
        // 같은 앱키로 새 연결이 인증되면 키움은 이전 연결을 1000으로 닫는다(관찰).
        replaced.forEach(Connection::closeNormally);
        return "0";
    }

    private String subscription(Connection connection, String operation, JsonNode message) {
        synchronized (lock) {
            var forced = requestRejections.get(operation);
            if (forced != null && !forced.isEmpty()) {
                return forced.poll();
            }
            if (!withinRate(connection.appKey, operation)) {
                return RATE_EXCEEDED;
            }
            String group = message.path("grp_no").asText();
            Map<String, Set<String>> requested = requested(message);
            return "REG".equals(operation)
                    ? connection.register(group, "1".equals(message.path("refresh").asText()), requested)
                    : connection.remove(group, requested);
        }
    }

    private boolean withinRate(String appKey, String operation) {
        var times = requestTimes.computeIfAbsent(appKey + ":" + operation, key -> new ArrayDeque<>());
        long now = scheduler.now();
        long windowStart = now - Duration.ofSeconds(1).toNanos();
        while (!times.isEmpty() && times.peekFirst() <= windowStart) {
            times.pollFirst();
        }
        if (times.size() >= RATE_LIMIT) {
            return false;
        }
        times.addLast(now);
        return true;
    }

    private static Map<String, Set<String>> requested(JsonNode message) {
        Map<String, Set<String>> byType = new LinkedHashMap<>();
        for (JsonNode entry : message.path("data")) {
            List<String> items = new ArrayList<>();
            entry.path("item").forEach(item -> items.add(item.asText()));
            for (JsonNode type : entry.path("type")) {
                byType.computeIfAbsent(type.asText(), key -> new LinkedHashSet<>()).addAll(items);
            }
        }
        return byType;
    }

    @Override
    public void close() throws Exception {
        synchronized (lock) {
            connections.stream().filter(connection -> connection.open)
                    .forEach(connection -> connection.socket.close(1000, ""));
        }
        server.close();
    }

    private final class Connection {
        private final int id;
        private final WebSocket socket;
        private final Map<String, Map<String, Set<String>>> groups = new HashMap<>();
        private volatile String appKey;
        private volatile boolean authenticated;
        private volatile boolean open = true;

        private Connection(int id, WebSocket socket) {
            this.id = id;
            this.socket = socket;
        }

        // 서버가 닫기 시작한 연결은 상대의 종료 응답을 기다리지 않고 닫힌 것으로 센다.
        private void closeNormally() {
            open = false;
            socket.close(1000, "");
        }

        private int stockCount() {
            return stocks(groups).size();
        }

        private String register(String group, boolean keep, Map<String, Set<String>> requested) {
            Map<String, Map<String, Set<String>>> next = copy(groups);
            Map<String, Set<String>> target = keep ? next.computeIfAbsent(group, key -> new HashMap<>()) : new HashMap<>();
            requested.forEach((type, items) -> target.computeIfAbsent(type, key -> new LinkedHashSet<>()).addAll(items));
            next.put(group, target);
            // 한도를 넘으면 묶음 전체를 거절한다. 한 그룹만으로 넘으면 105118, 그룹을 합쳐 넘으면 105115(관찰).
            if (stocks(Map.of(group, target)).size() > stockLimit) {
                return GROUP_STOCK_LIMIT;
            }
            if (stocks(next).size() > stockLimit) {
                return CONNECTION_STOCK_LIMIT;
            }
            groups.clear();
            groups.putAll(next);
            return "0";
        }

        private String remove(String group, Map<String, Set<String>> requested) {
            var target = groups.get(group);
            if (target == null) {
                return GROUP_NOT_FOUND;
            }
            requested.forEach((type, items) -> {
                var registered = target.get(type);
                if (registered != null) {
                    registered.removeAll(items);
                    if (registered.isEmpty() || items.isEmpty()) {
                        target.remove(type);
                    }
                }
            });
            if (target.isEmpty()) {
                groups.remove(group);
            }
            return "0";
        }

        private static Set<String> stocks(Map<String, Map<String, Set<String>>> groups) {
            Set<String> stocks = new HashSet<>();
            groups.values().forEach(group -> group.forEach((type, items) -> {
                if (!ACCOUNT_TYPES.contains(type)) {
                    items.stream().filter(item -> !item.isEmpty()).forEach(stocks::add);
                }
            }));
            return stocks;
        }

        private static Map<String, Map<String, Set<String>>> copy(Map<String, Map<String, Set<String>>> groups) {
            Map<String, Map<String, Set<String>>> copy = new HashMap<>();
            groups.forEach((group, types) -> {
                Map<String, Set<String>> typesCopy = new HashMap<>();
                types.forEach((type, items) -> typesCopy.put(type, new LinkedHashSet<>(items)));
                copy.put(group, typesCopy);
            });
            return copy;
        }
    }

    private final class Listener extends WebSocketListener {
        private Connection connection;

        @Override
        public void onOpen(WebSocket socket, Response response) {
            synchronized (lock) {
                connection = new Connection(connections.size() + 1, socket);
                connections.add(connection);
            }
        }

        @Override
        public void onMessage(WebSocket socket, String text) {
            if ("PING".equalsIgnoreCase(text.strip())) {
                return;
            }
            JsonNode message = JSON.readTree(text);
            String operation = message.path("trnm").asText();
            if ("PING".equals(operation)) {
                return;
            }
            String code;
            if ("LOGIN".equals(operation)) {
                code = login(connection, message);
            } else if (!connection.authenticated) {
                return;
            } else if ("REG".equals(operation) || "REMOVE".equals(operation)) {
                code = subscription(connection, operation, message);
            } else {
                return;
            }
            var command = new Command(connection.appKey, connection.id, operation, message, scheduler.now());
            received.add(command);
            unread.add(command);
            responseCodes.add(code);
            respond(connection, operation, code);
        }

        @Override
        public void onClosing(WebSocket socket, int code, String reason) {
            closed();
            socket.close(code, "");
        }

        @Override
        public void onClosed(WebSocket socket, int code, String reason) {
            closed();
        }

        @Override
        public void onFailure(WebSocket socket, Throwable failure, Response response) {
            closed();
        }

        private void closed() {
            if (connection != null) {
                connection.open = false;
            }
        }
    }
}
