package com.trade101.domain.order;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.trade101.domain.member.gateway.AuthMailGateway;
import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.order.dto.AmendOrderRequest;
import com.trade101.domain.order.dto.CancelOrderRequest;
import com.trade101.domain.order.dto.PlaceOrderRequest;
import com.trade101.domain.order.entity.OrderLog;
import com.trade101.domain.order.entity.OrderLog.Status;
import com.trade101.domain.order.gateway.OrderGateway;
import com.trade101.domain.order.gateway.OrderGateway.*;
import com.trade101.domain.order.repository.OrderLogRepository;
import com.trade101.domain.order.service.OrderLogService;
import com.trade101.domain.order.service.OrderPlacementService;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(properties = {
        "trade101.member.public-url=http://localhost:5173", "trade101.kiwoom.app-key=service-test-app",
        "trade101.kiwoom.secret-key=service-test-secret", "trade101.member.server-egress-ip=192.0.2.5",
        "trade101.member.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "trade101.member.fingerprint-key=AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE="})
@Testcontainers
@org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
class OrderPlacementIntegrationTest {
    @Container @ServiceConnection static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");
    static final MutableClock TIME = new MutableClock();
    @TestBean(name = "memberClock", methodName = "clock") Clock clock;
    static Clock clock() { return TIME; }
    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired OrderLogService logs;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean OrderLogRepository repository;
    @Autowired OrderPlacementService service;
    @Autowired ObjectMapper json;
    @Autowired com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider credentials;
    @Autowired com.trade101.infra.kiwoom.api.order.KiwoomOrderApi orderApi;
    @Autowired com.trade101.domain.member.gateway.MemberCredentialProtection protection;
    @Autowired com.trade101.domain.member.repository.MemberKiwoomConnectionRepository connections;
    @Autowired com.trade101.domain.account.gateway.AccountQueryGateway accounts;
    @MockitoBean OrderGateway gateway;
    @MockitoBean MemberSessionService sessions;
    @MockitoBean AuthMailGateway mail;
    long member;
    final Command command = new Command("BUY", "005930", "LIMIT", 1, 50000L);

    @BeforeEach
    void prepareMember() {
        TIME.instant = Instant.parse("2026-12-15T00:00:00Z");
        String email = UUID.randomUUID() + "@test.example";
        jdbc.update("INSERT INTO members(email_delivery,email_lookup) VALUES (?,?)", email, email);
        member = jdbc.queryForObject("SELECT id FROM members WHERE email_lookup=?", Long.class, email);
    }

    @ParameterizedTest
    @ValueSource(strings = {"BUY", "AMEND", "CANCEL"})
    @DisplayName("같은 키의 동시 최초 생성과 미전송 재시도는 각각 하나만 실행 권한을 얻는다")
    void acquire_claimsExactlyOnce_concurrentCreationAndRetry(String action) throws Exception {
        // given
        String key = UUID.randomUUID().toString();
        var requested = switch (action) {
            case "AMEND" -> new Command(action, "005930", null, 0, 70000L, "0000140");
            case "CANCEL" -> new Command(action, "005930", null, 1, null, "0000140");
            default -> command;
        };
        // when
        var created = race(key, requested);
        var original = repository.find(member, key).orElseThrow();
        logs.complete(original, new NotSent(ErrorCode.KIWOOM_RATE_LIMIT));
        var retried = race(key, requested);
        // then
        assertThat(created.stream().filter(OrderLogService.Claim::executable).count()).isEqualTo(1);
        assertThat(retried.stream().filter(OrderLogService.Claim::executable).count()).isEqualTo(1);
        var row = repository.find(member, key).orElseThrow();
        assertThat(row.id()).isEqualTo(original.id());
        assertThat(row.requestId()).isEqualTo(original.requestId());
        assertThat(row.createdAt()).isEqualTo(original.createdAt());
        assertThat(row.requestContent()).isEqualTo(original.requestContent());
        assertThat(row.processingStartedAt()).isAfter(original.processingStartedAt());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_logs WHERE member_id=?", Long.class, member)).isEqualTo(1);
    }

    private List<OrderLogService.Claim> race(String key, Command requested) throws Exception {
        var workers = Executors.newFixedThreadPool(8);
        var start = new CountDownLatch(1);
        try {
            var futures = new ArrayList<Future<OrderLogService.Claim>>();
            for (int i = 0; i < 8; i++) {
                futures.add(workers.submit(() -> {
                    start.await();
                    return logs.acquire(member, key, UUID.randomUUID().toString(), requested);
                }));
            }
            start.countDown();
            var results = new ArrayList<OrderLogService.Claim>();
            for (var future : futures) {
                results.add(future.get(15, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            workers.shutdownNow();
        }
    }


    @Test
    @DisplayName("기존 매수 로그는 대상 번호 없이 재응답하며 네 명령은 하나의 키 공간을 공유한다")
    void acquire_replaysLegacyAndRejectsDifferentCommands_sharedKey() {
        // given
        String oldKey = UUID.randomUUID().toString();
        String firstRequest = UUID.randomUUID().toString();
        String legacy = """
                {"price":50000,"quantity":1,"stockCode":"005930","action":"BUY","orderType":"LIMIT"}
                """;
        repository.insert(member, oldKey, firstRequest, legacy, TIME.instant);
        logs.complete(repository.find(member, oldKey).orElseThrow(), new Accepted("0000139"));
        var actions = List.of(command, new Command("SELL", "005930", "LIMIT", 1, 50000L),
                new Command("AMEND", "005930", null, 0, 50000L, "0000139"),
                new Command("CANCEL", "005930", null, 0, null, "0000139"));
        // when
        var replay = service.buy(new Identity(member, 1, "session"), oldKey, UUID.randomUUID().toString(),
                new PlaceOrderRequest("005930", "LIMIT", 1L, 50000L));
        // then
        assertThat(replay.orderNumber()).isEqualTo("0000139");
        assertThat(repository.find(member, oldKey).orElseThrow().requestId()).isEqualTo(firstRequest);
        for (var original : actions) {
            String key = UUID.randomUUID().toString();
            var attempt = logs.acquire(member, key, firstRequest, original).log();
            logs.complete(attempt, new Accepted("0000140"));
            for (var different : actions) {
                if (!original.equals(different)) {
                    assertThatThrownBy(() -> logs.acquire(member, key, UUID.randomUUID().toString(), different))
                            .isInstanceOfSatisfying(BusinessException.class, error ->
                                    assertThat(error.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_KEY_CONFLICT));
                }
            }
        }
        verifyNoInteractions(gateway);
    }

    @Test
    @DisplayName("정정·취소는 대상 번호와 새 접수 번호를 각각 기록하고 동일 요청에는 저장된 결과를 반환한다")
    void changeOrder_preservesOrderChain_successAndReplay() {
        // given
        var identity = new Identity(member, 1, "session");
        String amendKey = UUID.randomUUID().toString();
        String cancelKey = UUID.randomUUID().toString();
        String amendRequestId = UUID.randomUUID().toString();
        String cancelRequestId = UUID.randomUUID().toString();
        var amendment = new AmendOrderRequest("005930", 0L, 70000L);
        var cancellation = new CancelOrderRequest("005930", 1L);
        when(gateway.placeOrder(member, new Command("AMEND", "005930", null, 0, 70000L, "0000139")))
                .thenReturn(new Accepted("0000140"));
        when(gateway.placeOrder(member, new Command("CANCEL", "005930", null, 1, null, "0000140")))
                .thenReturn(new Accepted("0000141"));
        // when
        var amended = service.amend(identity, amendKey, amendRequestId, "0000139", amendment);
        var canceled = service.cancel(identity, cancelKey, cancelRequestId, amended.orderNumber(), cancellation);
        var replay = service.cancel(identity, cancelKey, UUID.randomUUID().toString(), amended.orderNumber(), cancellation);
        // then
        assertThat(canceled.orderNumber()).isEqualTo("0000141");
        assertThat(replay).isEqualTo(canceled);
        var amendLog = repository.find(member, amendKey).orElseThrow();
        var cancelLog = repository.find(member, cancelKey).orElseThrow();
        assertThat(json.readTree(amendLog.requestContent()).get("targetOrderNumber").asText()).isEqualTo("0000139");
        assertThat(amendLog.orderNumber()).isEqualTo("0000140");
        assertThat(json.readTree(cancelLog.requestContent()).get("targetOrderNumber").asText()).isEqualTo("0000140");
        assertThat(cancelLog.requestId()).isEqualTo(cancelRequestId);
        assertThat(cancelLog.orderNumber()).isEqualTo("0000141");
        assertThatThrownBy(() -> service.amend(identity, amendKey, amendRequestId, "139", amendment))
                .isInstanceOfSatisfying(BusinessException.class, error ->
                        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_KEY_CONFLICT));
        assertThatThrownBy(() -> service.amend(identity, amendKey, amendRequestId, "0000139",
                new AmendOrderRequest("005930", 1L, 70000L)))
                .isInstanceOfSatisfying(BusinessException.class, error ->
                        assertThat(error.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_KEY_CONFLICT));
        verify(gateway, times(2)).placeOrder(eq(member), any());
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "AMEND, ORDER_NOTHING_TO_CHANGE", "CANCEL, ORDER_NOTHING_TO_CHANGE",
            "AMEND, ORDER_CHANGE_QUANTITY_EXCEEDED", "CANCEL, ORDER_CHANGE_QUANTITY_EXCEEDED"})
    @DisplayName("정정·취소의 사유별 거절 코드를 저장하고 같은 키의 재제출에 같은 422 코드로 재응답한다")
    void changeOrder_replaysReasonRejection_sameKey(String action, ErrorCode rejection) {
        // given
        var identity = new Identity(member, 1, "session");
        String key = UUID.randomUUID().toString();
        boolean amend = action.equals("AMEND");
        var amendment = new AmendOrderRequest("005930", 2L, 70000L);
        var cancellation = new CancelOrderRequest("005930", 2L);
        when(gateway.placeOrder(eq(member), any())).thenReturn(new Rejected(rejection));
        // when
        var first = catchThrowable(() -> submitChange(identity, key, amend, amendment, cancellation));
        var replay = catchThrowable(() -> submitChange(identity, key, amend, amendment, cancellation));
        // then
        for (Throwable failure : List.of(first, replay)) {
            assertThat(failure).isInstanceOfSatisfying(BusinessException.class, error -> {
                assertThat(error.getErrorCode()).isEqualTo(rejection);
                assertThat(error.getErrorCode().getStatus().value()).isEqualTo(422);
            });
        }
        String storedCode = jdbc.queryForObject(
                "SELECT error_code FROM order_logs WHERE member_id=? AND idempotency_key=?", String.class, member, key);
        assertThat(storedCode).isEqualTo(rejection.name());
        assertThat(repository.find(member, key).orElseThrow().status()).isEqualTo(Status.REJECTED);
        verify(gateway).placeOrder(eq(member), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"BUY", "SELL"})
    @DisplayName("장 마감 거절 코드를 저장하고 같은 키의 재제출에 같은 422 코드로 재응답한다")
    void place_replaysMarketClosed_sameKey(String action) {
        // given
        var identity = new Identity(member, 1, "session");
        String key = UUID.randomUUID().toString();
        var request = new PlaceOrderRequest("005930", "MARKET", 1L, null);
        when(gateway.placeOrder(eq(member), any())).thenReturn(new Rejected(ErrorCode.ORDER_MARKET_CLOSED));
        // when
        var first = catchThrowable(() -> submitPlacement(identity, key, action, request));
        var replay = catchThrowable(() -> submitPlacement(identity, key, action, request));
        // then
        for (Throwable failure : List.of(first, replay)) {
            assertThat(failure).isInstanceOfSatisfying(BusinessException.class, error -> {
                assertThat(error.getErrorCode()).isEqualTo(ErrorCode.ORDER_MARKET_CLOSED);
                assertThat(error.getErrorCode().getStatus().value()).isEqualTo(422);
            });
        }
        String storedCode = jdbc.queryForObject(
                "SELECT error_code FROM order_logs WHERE member_id=? AND idempotency_key=?", String.class, member, key);
        assertThat(storedCode).isEqualTo("ORDER_MARKET_CLOSED");
        assertThat(repository.find(member, key).orElseThrow().status()).isEqualTo(Status.REJECTED);
        verify(gateway).placeOrder(eq(member), any());
    }

    private void submitPlacement(Identity identity, String key, String action, PlaceOrderRequest request) {
        if (action.equals("BUY")) {
            service.buy(identity, key, UUID.randomUUID().toString(), request);
        } else {
            service.sell(identity, key, UUID.randomUUID().toString(), request);
        }
    }

    private void submitChange(Identity identity, String key, boolean amend, AmendOrderRequest amendment,
            CancelOrderRequest cancellation) {
        if (amend) {
            service.amend(identity, key, UUID.randomUUID().toString(), "0000140", amendment);
        } else {
            service.cancel(identity, key, UUID.randomUUID().toString(), "0000140", cancellation);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("정정 결과 커밋 단계의 예외는 미확인을 반환하고 실제 저장 상태를 보존한다")
    void amend_returnsUnknown_resultCommitPhaseFails(boolean committed) {
        // given
        var identity = new Identity(member, 1, "session");
        String key = UUID.randomUUID().toString();
        String firstRequestId = UUID.randomUUID().toString();
        var amendment = new AmendOrderRequest("005930", 0L, 70000L);
        when(gateway.placeOrder(eq(member), any())).thenReturn(new Accepted("0000140"));
        doAnswer(call -> {
            var result = call.callRealMethod();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    if (!committed) {
                        throw new org.springframework.dao.DataAccessResourceFailureException("before commit");
                    }
                }

                @Override
                public void afterCommit() {
                    if (committed) {
                        throw new org.springframework.transaction.TransactionSystemException("after commit");
                    }
                }
            });
            return result;
        }).when(repository).complete(any(), eq(Status.ACCEPTED), any(), any());
        // when
        var first = catchThrowable(() -> service.amend(identity, key, firstRequestId, "0000139", amendment));
        // then
        assertThat(first).isInstanceOfSatisfying(BusinessException.class, error ->
                assertThat(error.getErrorCode()).isEqualTo(ErrorCode.ORDER_RESULT_UNKNOWN));
        var row = repository.find(member, key).orElseThrow();
        assertThat(row.requestId()).isEqualTo(firstRequestId);
        if (committed) {
            assertThat(row.status()).isEqualTo(Status.ACCEPTED);
            var replay = service.amend(identity, key, UUID.randomUUID().toString(), "0000139", amendment);
            assertThat(replay.orderNumber()).isEqualTo("0000140");
        } else {
            assertThat(row.status()).isEqualTo(Status.UNKNOWN);
            assertThat(row.orderNumber()).isNull();
            assertThatThrownBy(() -> service.amend(identity, key, UUID.randomUUID().toString(), "0000139", amendment))
                    .isInstanceOfSatisfying(BusinessException.class, error ->
                            assertThat(error.getErrorCode()).isEqualTo(ErrorCode.ORDER_RESULT_UNKNOWN));
        }
        verify(gateway).placeOrder(eq(member), any());
    }

    @Test
    @DisplayName("다른 재시도가 미전송으로 끝나도 오래된 조회로는 권한을 얻지 못하고 현재 결과를 반환한다")
    void buy_returnsCurrentResult_anotherRetryCompletesBeforeClaim() throws Exception {
        // given
        String key = UUID.randomUUID().toString();
        var original = logs.acquire(member, key, UUID.randomUUID().toString(), command).log();
        logs.complete(original, new NotSent(ErrorCode.KIWOOM_RATE_LIMIT));
        var identity = new Identity(member, 1, "session");
        var request = new PlaceOrderRequest("005930", "LIMIT", 1L, 50000L);
        var waiting = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var firstClaim = new java.util.concurrent.atomic.AtomicBoolean(true);
        doAnswer(call -> {
            if (firstClaim.compareAndSet(true, false)) {
                waiting.countDown();
                assertThat(resume.await(15, TimeUnit.SECONDS)).isTrue();
            }
            return call.callRealMethod();
        }).when(repository).claim(eq(original.id()), any(), any());
        when(gateway.placeOrder(eq(member), any())).thenReturn(new NotSent(ErrorCode.KIWOOM_CONNECTION_REQUIRED));
        var worker = Executors.newSingleThreadExecutor();

        try {
            // when
            TIME.instant = TIME.instant.plusSeconds(1);
            var delayed = worker.submit(() -> catchThrowable(() ->
                    service.buy(identity, key, UUID.randomUUID().toString(), request)));
            assertThat(waiting.await(15, TimeUnit.SECONDS)).isTrue();
            TIME.instant = TIME.instant.plusSeconds(1);
            var otherFailure = catchThrowable(() ->
                    service.buy(identity, key, UUID.randomUUID().toString(), request));
            var completed = repository.find(member, key).orElseThrow();
            resume.countDown();
            var delayedFailure = delayed.get(15, TimeUnit.SECONDS);

            // then
            assertThat(otherFailure).isInstanceOfSatisfying(BusinessException.class,
                    error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_CONNECTION_REQUIRED));
            assertThat(delayedFailure).isInstanceOfSatisfying(BusinessException.class,
                    error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_CONNECTION_REQUIRED));
            assertThat(completed.status()).isEqualTo(Status.NOT_SENT);
            assertThat(completed.processingStartedAt()).isEqualTo(TIME.instant);
            assertThat(repository.find(member, key).orElseThrow()).isEqualTo(completed);
            verify(gateway, times(1)).placeOrder(eq(member), any());

            // when
            when(gateway.placeOrder(eq(member), any())).thenReturn(new Accepted("0000123"));
            var fresh = service.buy(identity, key, UUID.randomUUID().toString(), request);

            // then
            var accepted = repository.find(member, key).orElseThrow();
            assertThat(fresh.orderNumber()).isEqualTo("0000123");
            assertThat(accepted.status()).isEqualTo(Status.ACCEPTED);
            assertThat(accepted.processingStartedAt()).isAfter(completed.processingStartedAt());
            assertThat(accepted.requestId()).isEqualTo(original.requestId());
            assertThat(accepted.createdAt()).isEqualTo(original.createdAt());
            verify(gateway, times(2)).placeOrder(eq(member), any());
        } finally {
            resume.countDown();
            worker.shutdownNow();
            assertThat(worker.awaitTermination(15, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    @DisplayName("1분 경계에서 정리하고 같은 처리의 확정 결과만 미확인 상태를 갱신한다")
    void expire_preservesConfirmedResult_andFencesPreviousAttempt() {
        // given
        String key = UUID.randomUUID().toString();
        var old = logs.acquire(member, key, UUID.randomUUID().toString(), command).log();
        logs.complete(old, new NotSent(ErrorCode.KIWOOM_RATE_LIMIT));
        TIME.instant = TIME.instant.plusSeconds(1);
        var current = logs.acquire(member, key, UUID.randomUUID().toString(), command).log();
        // when
        logs.complete(old, new Accepted("stale"));
        logs.complete(old, new Unknown());
        TIME.instant = current.processingStartedAt().plusSeconds(59);
        logs.expire();
        var before = repository.find(member, key).orElseThrow();
        TIME.instant = current.processingStartedAt().plusSeconds(60);
        logs.expire();
        var expired = repository.find(member, key).orElseThrow();
        logs.complete(current, new Accepted("0000000"));
        logs.expire();
        // then
        assertThat(before.status()).isEqualTo(Status.PROCESSING);
        assertThat(expired.status()).isEqualTo(Status.UNKNOWN);
        assertThat(repository.find(member, key).orElseThrow().orderNumber()).isEqualTo("0000000");
        assertThat(repository.find(member, key).orElseThrow().status()).isEqualTo(Status.ACCEPTED);
    }

    @Test
    @DisplayName("접수 결과는 커밋된 로그에 저장하고 동일 키를 재전송하지 않으며 새 키는 별개 주문이다")
    void buyAndSell_replaysAccepted_andAllowsNewIntent() {
        // given
        var identity = new Identity(member, 1, "session");
        String key = UUID.randomUUID().toString();
        var request = new PlaceOrderRequest("005930", "LIMIT", 1L, 50000L);
        when(gateway.placeOrder(eq(member), any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(repository.find(member, key)).isPresent();
            return new Accepted("0000123");
        });
        // when
        var first = service.buy(identity, key, UUID.randomUUID().toString(), request);
        var replay = service.buy(identity, key, UUID.randomUUID().toString(), request);
        service.buy(identity, UUID.randomUUID().toString(), UUID.randomUUID().toString(), request);
        var conflict = catchThrowable(() -> service.sell(identity, key, UUID.randomUUID().toString(), request));
        // then
        assertThat(replay).isEqualTo(first);
        assertThat(first.status()).isEqualTo("ACCEPTED");
        verify(gateway, times(2)).placeOrder(eq(member), any());
        assertThat(conflict).isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_KEY_CONFLICT));
    }

    @Test
    @DisplayName("명시적 거절과 결과 미확인은 로그와 오류를 보존하고 같은 키를 다시 실행하지 않는다")
    void sell_replaysErrors_rejectedAndUnknown() {
        // given
        var identity = new Identity(member, 1, "session");
        var request = new PlaceOrderRequest("005930", "MARKET", 1L, null);
        for (var result : List.of(new Rejected(ErrorCode.ORDER_REJECTED), new Unknown())) {
            String key = UUID.randomUUID().toString();
            when(gateway.placeOrder(eq(member), any())).thenReturn(result);
            // when
            var first = catchThrowable(() -> service.sell(identity, key, UUID.randomUUID().toString(), request));
            var replay = catchThrowable(() -> service.sell(identity, key, UUID.randomUUID().toString(), request));
            // then
            assertThat(first).isInstanceOf(BusinessException.class);
            assertThat(((BusinessException) replay).getErrorCode()).isEqualTo(((BusinessException) first).getErrorCode());
            assertThat(repository.find(member, key).orElseThrow().status())
                    .isEqualTo(result instanceof Rejected ? Status.REJECTED : Status.UNKNOWN);
        }
        verify(gateway, times(2)).placeOrder(eq(member), any());
    }

    @Test
    @DisplayName("Swagger는 주문 입력과 필수 UUID 헤더 및 접수·오류 계약을 제공한다")
    void getApiDocs_describesOrderContract_orderPlacementApi() throws Exception {
        // given
        String path = "/v3/api-docs";
        // when
        var response = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andReturn();
        var document = json.readTree(response.getResponse().getContentAsString());
        // then
        for (String action : List.of("buy", "sell")) {
            var operation = document.get("paths").get("/api/me/orders/" + action).get("post");
            assertThat(operation.get("security").toString()).contains("memberSession");
            assertThat(operation.get("requestBody").toString()).contains("PlaceOrderRequest");
            var parameters = operation.get("parameters");
            assertThat(parameters.size()).isEqualTo(1);
            assertThat(parameters.get(0).get("name").asText()).isEqualTo("Idempotency-Key");
            assertThat(parameters.get(0).get("required").asBoolean()).isTrue();
            for (String code : List.of("200", "400", "401", "403", "409", "422", "429", "502", "500")) {
                assertThat(operation.get("responses").has(code)).isTrue();
            }
            assertThat(operation.get("responses").get("422").get("description").asText())
                    .contains("ORDER_MARKET_CLOSED", "ORDER_REJECTED");
        }
        var requestSchema = document.at("/components/schemas/PlaceOrderRequest");
        assertThat(requestSchema.get("required").toString()).contains("stockCode", "orderType", "quantity");
        var properties = requestSchema.get("properties");
        assertThat(properties.get("stockCode").get("pattern").asText()).isEqualTo("^[0-9A-Z]{6}$");
        assertThat(properties.get("orderType").get("enum").toString()).contains("LIMIT", "MARKET");
        for (String field : List.of("quantity", "price")) {
            assertThat(properties.get(field).get("minimum").longValue()).isEqualTo(1);
            assertThat(properties.get(field).get("maximum").longValue()).isEqualTo(999999999999L);
        }

        for (String route : List.of("corrections", "cancellations")) {
            boolean amend = route.equals("corrections");
            String requestType = amend ? "AmendOrderRequest" : "CancelOrderRequest";
            var operation = document.get("paths").get("/api/me/orders/{targetOrderNumber}/" + route).get("post");
            assertThat(operation.get("security").toString()).contains("memberSession");
            assertThat(operation.get("requestBody").get("required").asBoolean()).isTrue();
            assertThat(operation.get("requestBody").toString()).contains(requestType);
            var parameters = operation.get("parameters");
            assertThat(parameters.size()).isEqualTo(3);
            for (var parameter : parameters) {
                assertThat(parameter.get("required").asBoolean()).isTrue();
                String parameterName = parameter.get("name").asText();
                if (parameterName.equals("targetOrderNumber")) {
                    assertThat(parameter.get("in").asText()).isEqualTo("path");
                    assertThat(parameter.get("schema").get("pattern").asText()).isEqualTo("[0-9]{1,7}");
                } else {
                    assertThat(parameter.get("in").asText()).isEqualTo("header");
                    assertThat(parameterName).isIn("Idempotency-Key", "X-CSRF-TOKEN");
                }
            }
            var responses = operation.get("responses");
            assertThat(responses.get("200").toString()).contains("OrderAcceptedResponse");
            for (String code : List.of("400", "401", "403", "409", "422", "429", "502", "500")) {
                assertThat(responses.has(code)).isTrue();
            }
            assertThat(responses.get("422").get("description").asText())
                    .contains("ORDER_REJECTED", "ORDER_NOTHING_TO_CHANGE", "ORDER_CHANGE_QUANTITY_EXCEEDED");
            var schema = document.at("/components/schemas/" + requestType);
            assertThat(schema.get("additionalProperties").asBoolean(true)).isFalse();
            assertThat(schema.get("required").toString()).contains("stockCode", "quantity");
            var fields = schema.get("properties");
            assertThat(fields.get("stockCode").get("pattern").asText()).isEqualTo("[0-9A-Z]{6}");
            assertThat(fields.get("quantity").get("minimum").longValue()).isZero();
            assertThat(fields.get("quantity").get("maximum").longValue()).isEqualTo(999999999999L);
            assertThat(fields.has("price")).isEqualTo(amend);
            assertThat(fields.has("orderType")).isFalse();
            if (amend) {
                assertThat(schema.get("required").toString()).contains("price");
                assertThat(fields.get("price").get("minimum").longValue()).isEqualTo(1);
                assertThat(fields.get("price").get("maximum").longValue()).isEqualTo(999999999999L);
            }
        }
        var indexes = jdbc.queryForList("SHOW INDEX FROM order_logs");
        assertThat(indexes.stream().map(row -> row.get("Key_name")).toList())
                .contains("PRIMARY", "uq_order_logs_member_key", "ix_order_logs_status_started_at");
    }

    @Test
    @Tag("kiwoom-mock-order")
    @DisplayName("명시적으로 선택한 모의투자 계좌에서 시장가 1주 매수·매도와 실제 로그 연결을 검증한다")
    void buyAndSell_verifiesRealMockOrders_optInOnly() throws Exception {
        // given
        assertThat(System.getenv("TRADE101_KIWOOM_MOCK_ORDER_VERIFY")).isEqualTo("1");
        var now = ZonedDateTime.now(ZoneId.of("Asia/Seoul"));
        // 검증 중 매도까지 확인할 시간을 확보하기 위한 실행기 정책이다.
        assertThat(now.getDayOfWeek().getValue()).isLessThanOrEqualTo(5);
        assertThat(now.toLocalTime()).isAfter(LocalTime.of(9, 5)).isBefore(LocalTime.of(15, 15));
        String appKey = System.getenv("KIWOOM_MOCK_ORDER_APP_KEY");
        String secret = System.getenv("KIWOOM_MOCK_ORDER_SECRET_KEY");
        assertThat(appKey != null && !appKey.isBlank() && secret != null && !secret.isBlank()).isTrue();
        var encrypted = protection.protect(member, new com.trade101.domain.member.gateway.MemberCredentialProtection.Keys(appKey, secret));
        var connection = new com.trade101.domain.member.entity.MemberKiwoomConnection(member);
        connection.replace(protection.fingerprint(appKey), encrypted.ciphertext(), encrypted.nonce(), encrypted.keyId(), Instant.now());
        connections.saveAndFlush(connection);
        var actual = new com.trade101.infra.kiwoom.adapter.KiwoomOrderAdapter(credentials, orderApi);
        when(gateway.placeOrder(eq(member), any())).thenAnswer(call -> actual.placeOrder(call.getArgument(0), call.getArgument(1)));
        var before = accounts.getBalance(member, Optional.empty());
        assertThat(before.nextCursor()).isNull();
        long initial = available(before);
        var identity = new Identity(member, 1, "verification");
        var request = new PlaceOrderRequest("005930", "MARKET", 1L, null);
        String buyKey = UUID.randomUUID().toString();
        String sellKey = UUID.randomUUID().toString();
        // when
        var buy = service.buy(identity, buyKey, UUID.randomUUID().toString(), request);
        assertThat(service.buy(identity, buyKey, UUID.randomUUID().toString(), request)).isEqualTo(buy);
        awaitAvailable(initial + 1);
        var sell = service.sell(identity, sellKey, UUID.randomUUID().toString(), request);
        assertThat(service.sell(identity, sellKey, UUID.randomUUID().toString(), request)).isEqualTo(sell);
        awaitAvailable(initial);
        // then
        assertThat(repository.find(member, buyKey).orElseThrow().orderNumber()).isEqualTo(buy.orderNumber());
        assertThat(repository.find(member, sellKey).orElseThrow().orderNumber()).isEqualTo(sell.orderNumber());
        assertThat(buy.status()).isEqualTo("ACCEPTED");
        assertThat(sell.status()).isEqualTo("ACCEPTED");
        verify(gateway, times(2)).placeOrder(eq(member), any());
        System.out.println("모의투자 시장가 매수·매도 각 1주 접수, 로그·동일 키 재요청, 매매가능수량 복원 확인");
    }

    private long available(com.trade101.domain.account.gateway.AccountQueryGateway.BalancePage balance) {
        assertThat(balance.nextCursor()).isNull();
        return balance.holdings().stream().filter(row -> "005930".equals(row.stockCode()))
                .map(row -> java.util.Objects.requireNonNull(row.availableOrderQuantity())).findFirst().orElse(0L);
    }

    private void awaitAvailable(long expected) throws InterruptedException {
        for (int attempt = 0; attempt < 10; attempt++) {
            Thread.sleep(1100);
            if (available(accounts.getBalance(member, Optional.empty())) == expected) {
                return;
            }
        }
        fail("예상 매매가능수량을 확인하지 못했습니다. 주문을 재전송하지 말고 모의 계좌 내역을 확인하세요.");
    }

    @Test
    @DisplayName("같은 멱등성 키라도 회원별 로그와 처리 결과는 분리된다")
    void acquire_isolatesMembers_sameIdempotencyKey() {
        // given
        String email = UUID.randomUUID() + "@test.example";
        jdbc.update("INSERT INTO members(email_delivery,email_lookup) VALUES (?,?)", email, email);
        long other = jdbc.queryForObject("SELECT id FROM members WHERE email_lookup=?", Long.class, email);
        String key = UUID.randomUUID().toString();
        // when
        var first = logs.acquire(member, key, UUID.randomUUID().toString(), command);
        var second = logs.acquire(other, key, UUID.randomUUID().toString(), command);
        logs.complete(first.log(), new Accepted("0000123"));
        logs.complete(second.log(), new Rejected(ErrorCode.ORDER_REJECTED));
        // then
        assertThat(first.executable()).isTrue();
        assertThat(second.executable()).isTrue();
        assertThat(first.log().id()).isNotEqualTo(second.log().id());
        assertThat(repository.find(member, key).orElseThrow().status()).isEqualTo(Status.ACCEPTED);
        assertThat(repository.find(other, key).orElseThrow().status()).isEqualTo(Status.REJECTED);
    }

    @Test
    @DisplayName("결과 저장 롤백 이후 새 트랜잭션에서 미확인을 저장하고 같은 키를 재전송하지 않는다")
    void buy_persistsUnknownInNewTransaction_resultUpdateRollsBack() {
        // given
        var identity = new Identity(member, 1, "session");
        String key = UUID.randomUUID().toString();
        var request = new PlaceOrderRequest("005930", "LIMIT", 1L, 50000L);
        when(gateway.placeOrder(eq(member), any())).thenReturn(new Accepted("0000123"));
        doAnswer(call -> {
            call.callRealMethod();
            throw new org.springframework.dao.DataAccessResourceFailureException("update rolled back");
        }).when(repository).complete(any(), eq(Status.ACCEPTED), any(), any());
        // when
        var first = catchThrowable(() -> service.buy(identity, key, UUID.randomUUID().toString(), request));
        var row = repository.find(member, key).orElseThrow();
        var replay = catchThrowable(() -> service.buy(identity, key, UUID.randomUUID().toString(), request));
        // then
        assertThat(((BusinessException) first).getErrorCode()).isEqualTo(ErrorCode.ORDER_RESULT_UNKNOWN);
        assertThat(((BusinessException) replay).getErrorCode()).isEqualTo(ErrorCode.ORDER_RESULT_UNKNOWN);
        assertThat(row.status()).isEqualTo(Status.UNKNOWN);
        assertThat(row.error()).isEqualTo(ErrorCode.ORDER_RESULT_UNKNOWN);
        assertThat(row.orderNumber()).isNull();
        verify(gateway).placeOrder(eq(member), any());
    }

    @Test
    @DisplayName("추가 저장도 실패하면 최초 로그를 유지하고 DB 복구 후 1분 기준으로 정리한다")
    void buy_preservesInitialLog_allResultUpdatesFail() {
        // given
        var identity = new Identity(member, 1, "session");
        String key = UUID.randomUUID().toString();
        var request = new PlaceOrderRequest("005930", "LIMIT", 1L, 50000L);
        when(gateway.placeOrder(eq(member), any())).thenReturn(new Rejected(ErrorCode.ORDER_REJECTED));
        doThrow(new org.springframework.dao.DataAccessResourceFailureException("unavailable"))
                .when(repository).complete(any(), any(), any(), any());
        // when
        var failure = catchThrowable(() -> service.buy(identity, key, UUID.randomUUID().toString(), request));
        var initial = repository.find(member, key).orElseThrow();
        var processing = catchThrowable(() -> service.buy(identity, key, UUID.randomUUID().toString(), request));
        doCallRealMethod().when(repository).complete(any(), any(), any(), any());
        TIME.instant = initial.processingStartedAt().plusSeconds(60);
        logs.expire();
        var replay = catchThrowable(() -> service.buy(identity, key, UUID.randomUUID().toString(), request));
        // then
        assertThat(((BusinessException) failure).getErrorCode()).isEqualTo(ErrorCode.ORDER_RESULT_UNKNOWN);
        assertThat(initial.status()).isEqualTo(Status.PROCESSING);
        assertThat(((BusinessException) processing).getErrorCode()).isEqualTo(ErrorCode.ORDER_PROCESSING);
        assertThat(((BusinessException) replay).getErrorCode()).isEqualTo(ErrorCode.ORDER_RESULT_UNKNOWN);
        var finalLog = repository.find(member, key).orElseThrow();
        assertThat(finalLog.id()).isEqualTo(initial.id());
        assertThat(finalLog.requestId()).isEqualTo(initial.requestId());
        verify(gateway).placeOrder(eq(member), any());
        verify(repository, times(2)).complete(any(), any(), any(), any());
    }

    @Test
    @DisplayName("미확인 추가 저장은 이미 커밋된 접수·거절이나 다른 처리 결과를 덮어쓰지 않는다")
    void complete_preservesTerminalResults_unknownFallback() {
        // given
        for (var result : List.of(new Accepted("0000123"), new Rejected(ErrorCode.ORDER_REJECTED))) {
            String key = UUID.randomUUID().toString();
            var attempt = logs.acquire(member, key, UUID.randomUUID().toString(), command).log();
            var confirmed = logs.complete(attempt, result);
            // when
            var fallback = logs.complete(attempt, new Unknown());
            // then
            assertThat(fallback).isEqualTo(confirmed);
        }
    }

    @Test
    @DisplayName("결과 저장이 잡고 있는 처리 중 행은 만료 처리에서 건너뛰어 데드락 없이 접수 결과를 저장한다")
    void expire_doesNotDeadlockResultSave_resultSaveHoldsPrimaryKey() throws Exception {
        // given
        TIME.instant = Instant.parse("2027-12-15T00:00:00Z");
        String key = UUID.randomUUID().toString();
        var attempt = logs.acquire(member, key, UUID.randomUUID().toString(), command).log();
        var primaryKeyLocked = new CountDownLatch(1);
        var saveResult = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            // complete UPDATE가 PK를 잠근 뒤 보조 인덱스를 잠그기 전의 순간을 행 잠금으로 고정한다.
            Future<?> resultSave = executor.submit(() -> newTransaction().executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT id FROM order_logs WHERE id=? FOR UPDATE", Long.class, attempt.id());
                primaryKeyLocked.countDown();
                awaitQuietly(saveResult);
                repository.complete(attempt, Status.ACCEPTED, "0000123", null);
            }));
            primaryKeyLocked.await(5, TimeUnit.SECONDS);
            // when
            Future<?> expiry = executor.submit(logs::expire);
            catchThrowable(() -> expiry.get(500, TimeUnit.MILLISECONDS));
            saveResult.countDown();
            var resultSaveFailure = catchThrowable(() -> resultSave.get(10, TimeUnit.SECONDS));
            var expiryFailure = catchThrowable(() -> expiry.get(10, TimeUnit.SECONDS));
            // then
            assertThat(resultSaveFailure).isNull();
            assertThat(expiryFailure).isNull();
            var saved = repository.find(member, key).orElseThrow();
            assertThat(saved.status()).isEqualTo(Status.ACCEPTED);
            assertThat(saved.orderNumber()).isEqualTo("0000123");
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("잠긴 만료 대상은 기다리지 않고 건너뛴 뒤 잠금이 풀리면 다음 정리에서 미확인으로 전환한다")
    void expire_skipsLockedRowUntilReleased_rowLockedByAnotherTransaction() throws Exception {
        // given
        TIME.instant = Instant.parse("2027-12-16T00:00:00Z");
        String key = UUID.randomUUID().toString();
        var attempt = logs.acquire(member, key, UUID.randomUUID().toString(), command).log();
        TIME.instant = attempt.processingStartedAt().plusSeconds(60);
        var rowLocked = new CountDownLatch(1);
        var releaseLock = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> lockHolder = executor.submit(() -> newTransaction().executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT id FROM order_logs WHERE id=? FOR UPDATE", Long.class, attempt.id());
                rowLocked.countDown();
                awaitQuietly(releaseLock);
            }));
            rowLocked.await(5, TimeUnit.SECONDS);
            // when
            var lockedExpiry = catchThrowable(() -> executor.submit(logs::expire).get(5, TimeUnit.SECONDS));
            var whileLocked = repository.find(member, key).orElseThrow();
            releaseLock.countDown();
            lockHolder.get(10, TimeUnit.SECONDS);
            logs.expire();
            // then
            assertThat(lockedExpiry).isNull();
            assertThat(whileLocked.status()).isEqualTo(Status.PROCESSING);
            assertThat(repository.find(member, key).orElseThrow().status()).isEqualTo(Status.UNKNOWN);
        } finally {
            executor.shutdownNow();
        }
    }

    private TransactionTemplate newTransaction() {
        var transaction = new TransactionTemplate(transactionManager);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return transaction;
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    static class MutableClock extends Clock {
        volatile Instant instant = Instant.parse("2026-12-15T00:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return instant; }
    }
}
