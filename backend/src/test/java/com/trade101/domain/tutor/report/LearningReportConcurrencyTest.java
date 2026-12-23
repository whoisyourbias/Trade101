package com.trade101.domain.tutor.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.trade101.domain.tutor.entity.TutorialCompletion;
import com.trade101.domain.tutor.gateway.LearningReportWriter;
import com.trade101.domain.tutor.gateway.ReportWritingFailure;
import com.trade101.domain.tutor.repository.LearningReportGenerationRepository;
import com.trade101.domain.tutor.repository.LearningReportRepository;
import com.trade101.domain.tutor.repository.TutorialCompletionRepository;
import com.trade101.domain.tutor.service.LearningReportService;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.net.CookieManager;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.ObjectMapper;

@Testcontainers
@DirtiesContext
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "trade101.kiwoom.app-key=test",
        "trade101.kiwoom.secret-key=test", 
        "trade101.gms.api-key=",
        "server.servlet.session.cookie.secure=false"
})
class LearningReportConcurrencyTest {
    @Container @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");
    private static final Instant NOW = Instant.parse("2026-12-22T00:00:00.123456Z");
    private static final ReportNarrative NARRATIVE = new ReportNarrative("요약", "강점", "보완점", null, "조언");
    @Autowired LearningReportService learningReportService;
    @Autowired LearningReportGenerationRepository learningReportGenerationRepository;
    @Autowired LearningReportRepository learningReportRepository;
    @Autowired TutorialCompletionRepository tutorialCompletionRepository;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired ObjectMapper objectMapper;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;
    @MockitoBean LearningReportWriter learningReportWriter;
    @MockitoBean Clock clock;
    @LocalServerPort int port;
    private long memberId;

    @BeforeEach
    void setUp() {
        String email = UUID.randomUUID() + "@test.example";
        jdbcTemplate.update("INSERT INTO members (email_delivery, email_lookup, password_hash, email_verified_at) "
                + "VALUES (?, ?, ?, CURRENT_TIMESTAMP(6))", email, email, passwordEncoder.encode("Report167-test!"));
        memberId = jdbcTemplate.queryForObject("SELECT id FROM members WHERE email_lookup = ?", Long.class, email);
        complete();
        when(clock.instant()).thenReturn(NOW);
        when(learningReportWriter.write(anyString(), anyString(), anyInt())).thenReturn(NARRATIVE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("동시 생성 중 하나만 작성하고 다른 요청은 생성 중 오류를 받는다")
    void generate_rejectsDuplicate_writerInProgress(boolean expired) throws Exception {
        // given
        if (expired) {
            learningReportGenerationRepository.tryAcquire(memberId, NOW.minusSeconds(121));
        }
        var entered = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        blockWriter(entered, finish);
        var executor = Executors.newFixedThreadPool(2);

        // when
        var first = executor.submit(() -> learningReportService.generate(memberId));
        try {
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> learningReportService.generate(memberId))
                    .isInstanceOfSatisfying(BusinessException.class,
                            exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TUTOR_REPORT_GENERATING));
        } finally {
            finish.countDown();
            executor.shutdown();
        }

        // then
        assertThat(first.get(10, TimeUnit.SECONDS).sections()).isNotEmpty();
        verify(learningReportWriter, times(1)).write(anyString(), anyString(), anyInt());
        assertThat(learningReportGenerationRepository.findStartedAt(memberId)).isEmpty();
    }

    @Test
    @DisplayName("정확히 2분 지난 권한은 이어받고 성공 뒤 해제한다")
    void generate_takesOverExpiredGeneration_twoMinutesElapsed() {
        // given
        learningReportGenerationRepository.tryAcquire(memberId, NOW.minusSeconds(120));

        // when
        var report = learningReportService.generate(memberId);

        // then
        assertThat(report.sections()).isNotEmpty();
        verify(learningReportWriter).write(anyString(), anyString(), anyInt());
        assertThat(learningReportGenerationRepository.findStartedAt(memberId)).isEmpty();
    }

    @Test
    @DisplayName("실패 뒤 권한이 해제되어 다음 생성 요청이 성공한다")
    void generate_releasesGeneration_writerFailure() {
        // given
        when(learningReportWriter.write(anyString(), anyString(), anyInt()))
                .thenThrow(new ReportWritingFailure(ReportWritingFailure.FailureType.TIMEOUT)).thenReturn(NARRATIVE);

        // when
        var failure = org.assertj.core.api.Assertions.catchThrowable(() -> learningReportService.generate(memberId));
        var released = learningReportGenerationRepository.findStartedAt(memberId);
        var retry = learningReportService.generate(memberId);

        // then
        assertThat(failure).isInstanceOfSatisfying(BusinessException.class,
                exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.TUTOR_REPORT_GENERATION_FAILED));
        assertThat(released).isEmpty();
        assertThat(retry.sections()).isNotEmpty();
        assertThat(learningReportGenerationRepository.findStartedAt(memberId)).isEmpty();
    }

    @Test
    @DisplayName("저장본 재사용은 생성 권한과 무관하며 생성 중 조회 API도 이전 저장본을 반환한다")
    void findLatest_returnsPreviousReport_regenerationInProgress() throws Exception {
        // given
        var original = learningReportService.generate(memberId);
        learningReportGenerationRepository.tryAcquire(memberId, NOW);
        var reused = learningReportService.generate(memberId);
        learningReportGenerationRepository.release(memberId, NOW);
        complete();
        var client = authenticatedClient();
        var entered = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        blockWriter(entered, finish);
        var executor = Executors.newSingleThreadExecutor();

        // when
        var generating = executor.submit(() -> learningReportService.generate(memberId));
        HttpResponse<String> latest;
        try {
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
            latest = client.send(HttpRequest.newBuilder(uri("/api/me/tutor/reports/latest")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
        } finally {
            finish.countDown();
            executor.shutdown();
        }

        // then
        generating.get(10, TimeUnit.SECONDS);
        assertThat(reused).isEqualTo(original);
        assertThat(latest.statusCode()).isEqualTo(200);
        assertThat(objectMapper.readTree(latest.body()).get("data"))
                .isEqualTo(objectMapper.valueToTree(original));
        assertThat(learningReportGenerationRepository.findStartedAt(memberId)).isEmpty();
    }

    @Test
    @DisplayName("클라이언트가 연결을 끊어도 작성과 저장 및 권한 해제를 마친다")
    void generate_persistsAndReleases_disconnectedHttpClient() throws Exception {
        // given
        var client = authenticatedClient();
        var csrf = objectMapper.readTree(client.send(HttpRequest.newBuilder(uri("/api/auth/csrf")).GET().build(),
                HttpResponse.BodyHandlers.ofString()).body()).get("data");
        String cookies = client.cookieHandler().orElseThrow().get(uri("/"), java.util.Map.of())
                .get("Cookie").stream().collect(java.util.stream.Collectors.joining("; "));
        var entered = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        blockWriter(entered, finish);
        var socket = new Socket("localhost", port);
        socket.setSoLinger(true, 0);

        // when
        try {
            String request = "POST /api/me/tutor/reports HTTP/1.1\r\nHost: localhost:" + port
                    + "\r\nCookie: " + cookies + "\r\n" + csrf.get("headerName").asString() + ": "
                    + csrf.get("token").asString() + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
            socket.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
            socket.getOutputStream().flush();
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            socket.close();
            finish.countDown();
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline && (learningReportRepository.findByMemberId(memberId).isEmpty()
                || learningReportGenerationRepository.findStartedAt(memberId).isPresent())) {
            Thread.sleep(20);
        }

        // then
        assertThat(learningReportService.findLatest(memberId).sections()).isNotEmpty();
        assertThat(learningReportGenerationRepository.findStartedAt(memberId)).isEmpty();
        verify(learningReportWriter).write(anyString(), anyString(), anyInt());
    }

    private void complete() {
        tutorialCompletionRepository.saveAndFlush(new TutorialCompletion(memberId, "tutorial-2-5", 0, 0, NOW));
    }

    private void blockWriter(CountDownLatch entered, CountDownLatch finish) {
        when(learningReportWriter.write(anyString(), anyString(), anyInt())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            entered.countDown();
            assertThat(finish.await(10, TimeUnit.SECONDS)).isTrue();
            return NARRATIVE;
        });
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private HttpClient authenticatedClient() throws Exception {
        var client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        String email = jdbcTemplate.queryForObject("SELECT email_lookup FROM members WHERE id = ?", String.class, memberId);
        var csrf = objectMapper.readTree(client.send(HttpRequest.newBuilder(uri("/api/auth/csrf")).GET().build(),
                HttpResponse.BodyHandlers.ofString()).body()).get("data");
        var login = HttpRequest.newBuilder(uri("/api/auth/login")).header("Content-Type", "application/json")
                .header(csrf.get("headerName").asString(), csrf.get("token").asString())
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(
                        java.util.Map.of("email", email, "password", "Report167-test!")))).build();
        assertThat(client.send(login, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
        return client;
    }

}
