package com.trade101.domain.order;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.trade101.domain.member.gateway.AuthMailGateway;
import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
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
class OrderPlacementIntegrationTest {
    @Container @ServiceConnection static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");
    static final MutableClock TIME = new MutableClock();
    @TestBean(name = "memberClock", methodName = "clock") Clock clock;
    static Clock clock() { return TIME; }
    @Autowired JdbcTemplate jdbc;
    @Autowired OrderLogService logs;
    @Autowired OrderLogRepository repository;
    @Autowired OrderPlacementService service;
    @Autowired ObjectMapper json;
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

    @Test
    @DisplayName("같은 키의 동시 최초 생성과 미전송 재시도는 각각 하나만 실행 권한을 얻는다")
    void acquire_claimsExactlyOnce_concurrentCreationAndRetry() throws Exception {
        // given
        String key = UUID.randomUUID().toString();
        // when
        var created = race(key);
        var original = repository.find(member, key).orElseThrow();
        logs.complete(original, new NotSent(ErrorCode.KIWOOM_RATE_LIMIT));
        var retried = race(key);
        // then
        assertThat(created.stream().filter(OrderLogService.Claim::executable).count()).isEqualTo(1);
        assertThat(retried.stream().filter(OrderLogService.Claim::executable).count()).isEqualTo(1);
        var row = repository.find(member, key).orElseThrow();
        assertThat(row.id()).isEqualTo(original.id());
        assertThat(row.requestId()).isEqualTo(original.requestId());
        assertThat(row.createdAt()).isEqualTo(original.createdAt());
        assertThat(row.processingStartedAt()).isAfter(original.processingStartedAt());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM order_logs WHERE member_id=?", Long.class, member)).isEqualTo(1);
    }

    private List<OrderLogService.Claim> race(String key) throws Exception {
        var workers = Executors.newFixedThreadPool(8);
        var start = new CountDownLatch(1);
        try {
            var futures = new ArrayList<Future<OrderLogService.Claim>>();
            for (int i = 0; i < 8; i++) {
                futures.add(workers.submit(() -> {
                    start.await();
                    return logs.acquire(member, key, UUID.randomUUID().toString(), command);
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
    void place_replaysAccepted_andAllowsNewIntent() {
        // given
        var identity = new Identity(member, 1, "session");
        String key = UUID.randomUUID().toString();
        var request = json.readTree("{\"stockCode\":\"005930\",\"orderType\":\"LIMIT\",\"quantity\":1,\"price\":50000}");
        when(gateway.placeOrder(eq(member), any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(repository.find(member, key)).isPresent();
            return new Accepted("0000123");
        });
        // when
        var first = service.place(identity, key, UUID.randomUUID().toString(), "BUY", request);
        var replay = service.place(identity, key, UUID.randomUUID().toString(), "BUY", request);
        service.place(identity, UUID.randomUUID().toString(), UUID.randomUUID().toString(), "BUY", request);
        var conflict = catchThrowable(() -> service.place(identity, key, UUID.randomUUID().toString(), "SELL", request));
        // then
        assertThat(replay).isEqualTo(first);
        assertThat(first.status()).isEqualTo("ACCEPTED");
        verify(gateway, times(2)).placeOrder(eq(member), any());
        assertThat(conflict).isInstanceOfSatisfying(BusinessException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.IDEMPOTENCY_KEY_CONFLICT));
    }

    @Test
    @DisplayName("명시적 거절과 결과 미확인은 로그와 오류를 보존하고 같은 키를 다시 실행하지 않는다")
    void place_replaysErrors_rejectedAndUnknown() {
        // given
        var identity = new Identity(member, 1, "session");
        var request = json.readTree("{\"stockCode\":\"005930\",\"orderType\":\"MARKET\",\"quantity\":1}");
        for (var result : List.of(new Rejected(ErrorCode.ORDER_REJECTED), new Unknown())) {
            String key = UUID.randomUUID().toString();
            when(gateway.placeOrder(eq(member), any())).thenReturn(result);
            // when
            var first = catchThrowable(() -> service.place(identity, key, UUID.randomUUID().toString(), "SELL", request));
            var replay = catchThrowable(() -> service.place(identity, key, UUID.randomUUID().toString(), "SELL", request));
            // then
            assertThat(first).isInstanceOf(BusinessException.class);
            assertThat(((BusinessException) replay).getErrorCode()).isEqualTo(((BusinessException) first).getErrorCode());
            assertThat(repository.find(member, key).orElseThrow().status())
                    .isEqualTo(result instanceof Rejected ? Status.REJECTED : Status.UNKNOWN);
        }
        verify(gateway, times(2)).placeOrder(eq(member), any());
    }

    static class MutableClock extends Clock {
        volatile Instant instant = Instant.parse("2026-12-15T00:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return instant; }
    }
}
