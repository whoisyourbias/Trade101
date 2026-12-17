package com.trade101.domain.member;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.trade101.domain.member.gateway.AuthMailGateway;
import com.trade101.domain.member.gateway.KiwoomCredentialVerifier;
import com.trade101.domain.member.gateway.MemberCredentialProtection.Keys;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.global.sse.QueuedMemberStream;
import com.trade101.global.sse.SseConnectionRegistry;
import com.trade101.global.sse.SseMemberIdentity;
import com.trade101.global.sse.SseEventPublisher;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.domain.member.repository.MemberKiwoomConnectionRepository;
import com.trade101.domain.member.repository.MemberRepository;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.CountDownLatch;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {
        "trade101.member.public-url=http://localhost:5173",
        "trade101.kiwoom.app-key=service-test-app",
        "trade101.kiwoom.secret-key=service-test-secret",
        "trade101.member.server-egress-ip=192.0.2.5",
        "trade101.member.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "trade101.member.fingerprint-key=AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE="
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class MemberSignupIntegrationTest {
    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @MockitoBean AuthMailGateway mail;
    @MockitoBean KiwoomCredentialVerifier verifier;
    @Autowired KiwoomCredentialProvider credentialProvider;
    @Autowired MemberKiwoomConnectionRepository connections;
    @Autowired MemberRepository members;
    @Autowired SseConnectionRegistry streams;
    @Autowired SseMemberIdentity streamIdentity;
    @Autowired SseEventPublisher sse;
    @MockitoBean Clock memberClock;
    private static final Instant START = Instant.parse("2026-12-08T06:00:00Z");

    @BeforeEach
    void configureClock() {
        when(memberClock.instant()).thenReturn(START);
    }

    @Test
    @DisplayName("이메일을 확인한 회원만 로그인하고 재설정하면 이전 두 로그인은 종료된다")
    void auth_acceptsConfirmedEmailAndRevokesPreviousSessions_whenPasswordReset() throws Exception {
        // given
        var messages = new LinkedBlockingQueue<String>();
        doAnswer(call -> { messages.add(call.getArgument(2)); return null; })
                .when(mail).send(anyString(), anyString(), anyString());
        var browser = new MockHttpSession();
        ObjectNode signup = json.createObjectNode().put("email", "user@example.test");
        ObjectNode credentials = signup.deepCopy().put("password", "initial password with spaces");

        // when
        mvc.perform(post("/api/auth/signup").session(browser).contentType("application/json")
                        .content(signup.toString()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("CSRF_INVALID"));
        change(browser, "/api/auth/signup", signup).andExpect(status().isAccepted());
        change(browser, "/api/auth/login", credentials).andExpect(status().isUnauthorized());
        String signupLink = messages.poll(Duration.ofSeconds(5).toMillis(), TimeUnit.MILLISECONDS);
        assertThat(signupLink).contains("#token=");
        ObjectNode confirm = json.createObjectNode()
                .put("token", signupLink.split("#token=")[1]).put("password", credentials.get("password").asText());
        change(browser, "/api/auth/email-verification/confirm", confirm).andExpect(status().isOk());
        change(browser, "/api/auth/email-verification/confirm", confirm)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("AUTH_LINK_INVALID"));
        String before = browser.getId();
        change(browser, "/api/auth/login", credentials).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.showKiwoomOnboarding").value(true));
        assertThat(browser.getId()).isNotEqualTo(before);
        var otherBrowser = new MockHttpSession();
        change(otherBrowser, "/api/auth/login", credentials).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.showKiwoomOnboarding").value(false));
        var resetBrowser = new MockHttpSession();
        change(resetBrowser, "/api/auth/password-reset/request", signup).andExpect(status().isAccepted());
        String resetLink = messages.poll(Duration.ofSeconds(5).toMillis(), TimeUnit.MILLISECONDS);
        assertThat(resetLink).contains("#token=");
        change(resetBrowser, "/api/auth/password-reset/confirm", json.createObjectNode()
                .put("token", resetLink.split("#token=")[1]).put("newPassword", "replacement password")).andExpect(status().isOk());

        // then
        for (var prior : new MockHttpSession[]{browser, otherBrowser}) {
            mvc.perform(get("/api/me/kiwoom-connection").session(prior))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        }
        change(resetBrowser, "/api/auth/login", credentials).andExpect(status().isUnauthorized());
        change(resetBrowser, "/api/auth/login", credentials.put("password", "replacement password"))
                .andExpect(status().isOk());
        change(resetBrowser, "/api/auth/logout", json.createObjectNode()).andExpect(status().isOk());
        mvc.perform(get("/api/me/kiwoom-connection").session(resetBrowser))
                .andExpect(status().isUnauthorized());
        var idleBrowser = new MockHttpSession();
        change(idleBrowser, "/api/auth/login", credentials).andExpect(status().isOk());
        when(memberClock.instant()).thenReturn(START.plus(Duration.ofMinutes(30)));
        mvc.perform(get("/api/me/kiwoom-connection").session(idleBrowser))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
        mvc.perform(get("/api/health")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("같은 키를 동시에 등록하면 한 회원만 연결되며 교체 실패가 기존 키에 영향을 주지 않는다")
    void connect_keepsOneEncryptedRegistration_whenTwoMembersSubmitSameKey() throws Exception {
        // given
        var messages = new LinkedBlockingQueue<String>();
        doAnswer(call -> { messages.add(call.getArgument(2)); return null; })
                .when(mail).send(anyString(), anyString(), anyString());
        var first = new MockHttpSession();
        var second = new MockHttpSession();
        long firstId = createVerified(first, "first@example.test", messages);
        long secondId = createVerified(second, "second@example.test", messages);
        var barrier = new CyclicBarrier(2);
        var shared = new Keys("shared-app", "shared-secret");
        doAnswer(call -> { barrier.await(5, TimeUnit.SECONDS); return null; }).when(verifier).verify(shared);
        ObjectNode candidate = registration(shared.appKey(), shared.secretKey());

        // when
        ExecutorService executor = Executors.newFixedThreadPool(2);
        int firstStatus;
        int secondStatus;
        try {
            var a = executor.submit(() -> mutation(first, candidate).andReturn().getResponse().getStatus());
            var b = executor.submit(() -> mutation(second, candidate).andReturn().getResponse().getStatus());
            firstStatus = a.get(10, TimeUnit.SECONDS);
            secondStatus = b.get(10, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }

        // then
        assertThat(new int[]{firstStatus, secondStatus}).containsExactlyInAnyOrder(200, 409);
        var owner = firstStatus == 200 ? first : second;
        var otherBrowser = firstStatus == 200 ? second : first;
        long ownerId = firstStatus == 200 ? firstId : secondId;
        long otherId = firstStatus == 200 ? secondId : firstId;
        assertThat(connections.findById(otherId)).isEmpty();
        long authVersion = members.authVersion(ownerId).orElseThrow();
        assertThat(members.authenticatedConnectionVersion(ownerId, authVersion))
                .contains(members.connectionVersion(ownerId).orElseThrow());
        assertThat(members.authenticatedConnectionVersion(ownerId, authVersion + 1)).isEmpty();
        var saved = connections.findById(ownerId).orElseThrow();
        assertThat(new String(saved.getCredentialCiphertext(), java.nio.charset.StandardCharsets.UTF_8))
                .doesNotContain("shared-app", "shared-secret");
        assertThat(credentialProvider.getMemberCredential(ownerId).appKey()).isEqualTo("shared-app");
        assertThat(credentialProvider.getServiceCredential().appKey()).isEqualTo("service-test-app");
        mutation(otherBrowser, registration("another-app", "another-secret")).andExpect(status().isOk());
        assertThat(credentialProvider.getMemberCredential(otherId).appKey()).isEqualTo("another-app");
        doThrow(new BusinessException(ErrorCode.KIWOOM_IP_UNREGISTERED)).when(verifier)
                .verify(new Keys("failed-app", "failed-secret"));
        mutation(owner, registration("failed-app", "failed-secret")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("KIWOOM_IP_UNREGISTERED"));
        assertThat(credentialProvider.getMemberCredential(ownerId).appKey()).isEqualTo("shared-app");

        mutation(owner, registration("service-test-app", "collision")).andExpect(status().isConflict());
        var old = credentialProvider.getMemberCredential(ownerId);
        mutation(owner, registration("new-app", "new-secret")).andExpect(status().isOk());
        org.assertj.core.api.Assertions.assertThatThrownBy(old::requireCurrent).isInstanceOf(BusinessException.class);
        var current = credentialProvider.getMemberCredential(ownerId);
        assertThat(current.appKey()).isEqualTo("new-app");
        assertThat(credentialProvider.getMemberCredential(otherId).appKey()).isEqualTo("another-app");
        change(owner, "/api/me/kiwoom-connection/disconnect", json.createObjectNode()
                .put("currentPassword", "initial password with spaces")).andExpect(status().isOk());
        org.assertj.core.api.Assertions.assertThatThrownBy(current::requireCurrent).isInstanceOf(BusinessException.class);
        mvc.perform(get("/api/me/kiwoom-connection").session(owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DISCONNECTED"))
                .andExpect(jsonPath("$.data.serverEgressIp").value("192.0.2.5"));
    }

    @Test
    @DisplayName("이메일을 재요청하면 이전 링크가 즉시 만료되고 새 링크도 24시간 후 사용할 수 없다")
    void confirm_rejectsSupersededAndExpiredLinks_whenEmailIsRequestedAgain() throws Exception {
        // given
        var messages = new LinkedBlockingQueue<String>();
        doAnswer(call -> { messages.add(call.getArgument(2)); return null; })
                .when(mail).send(anyString(), anyString(), anyString());
        var browser = new MockHttpSession();
        var input = json.createObjectNode().put("email", "renew@example.test");
        change(browser, "/api/auth/signup", input).andExpect(status().isAccepted());
        String first = messages.poll(5, TimeUnit.SECONDS);
        assertThat(first).contains("#token=");

        // when
        change(browser, "/api/auth/email-verification/resend", input)
                .andExpect(status().isTooManyRequests());
        when(memberClock.instant()).thenReturn(START.plusSeconds(61));
        change(browser, "/api/auth/email-verification/resend", input).andExpect(status().isAccepted());
        String latest = messages.poll(5, TimeUnit.SECONDS);
        assertThat(latest).contains("#token=").isNotEqualTo(first);

        // then
        var confirmation = json.createObjectNode().put("token", first.split("#token=")[1])
                .put("password", "initial password with spaces");
        change(browser, "/api/auth/email-verification/confirm", confirmation)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("AUTH_LINK_INVALID"));
        when(memberClock.instant()).thenReturn(START.plusSeconds(61).plus(Duration.ofHours(24)));
        change(browser, "/api/auth/email-verification/confirm", confirmation.put("token", latest.split("#token=")[1]))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("AUTH_LINK_INVALID"));
    }

    @Test
    @DisplayName("만료된 설정에서는 처음부터 로그인을 요구하고 유효한 세션의 CSRF 오류는 보존한다")
    void mutate_promptsLogin_whenConnectionSettingsSessionExpires() throws Exception {
        // given
        var messages = captureMail();
        var browser = new MockHttpSession();
        createVerified(browser, "settings-expired@example.test", messages);
        var input = registration("test-candidate", "test-secret");
        var settings = "/api/me/kiwoom-connection";
        mvc.perform(put(settings).session(browser).contentType("application/json").content(input.toString()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("CSRF_INVALID"));

        // when
        when(memberClock.instant()).thenReturn(START.plus(Duration.ofMinutes(30)));
        var expired = mvc.perform(put(settings).session(browser).contentType("application/json")
                .content(input.toString()));

        // then
        expired.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"));
    }

    @Test
    @DisplayName("재설정 링크 만료와 대체·재사용은 비밀번호와 인증 버전을 바꾸지 않는다")
    void reset_updatesOnlyOnce_whenLinksExpireOrAreReplaced() throws Exception {
        // given
        var messages = captureMail();
        var browser = new MockHttpSession();
        String email = "reset-boundary@example.test";
        long id = createVerified(new MockHttpSession(), email, messages);
        var input = json.createObjectNode().put("email", email);
        String request = "/api/auth/password-reset/request";
        String confirm = "/api/auth/password-reset/confirm";
        change(browser, request, input).andExpect(status().isAccepted());
        String original = mailToken(messages);

        // when
        Instant boundary = START.plus(Duration.ofMinutes(30));
        when(memberClock.instant()).thenReturn(boundary);
        var expired = change(browser, confirm, reset(original));

        // then
        expired.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("AUTH_LINK_INVALID"));
        assertThat(members.authVersion(id)).contains(0L);

        // when
        change(browser, request, input).andExpect(status().isAccepted());
        String superseded = mailToken(messages);
        when(memberClock.instant()).thenReturn(boundary.plusSeconds(61));
        change(browser, request, input).andExpect(status().isAccepted());
        String latest = mailToken(messages);

        // then
        change(browser, confirm, reset(superseded)).andExpect(status().isBadRequest());
        assertThat(members.authVersion(id)).contains(0L);
        change(browser, confirm, reset(latest)).andExpect(status().isOk());
        change(new MockHttpSession(), confirm, reset(latest).put("newPassword", "replay ignored password"))
                .andExpect(status().isBadRequest());
        assertThat(members.authVersion(id)).contains(1L);
        change(new MockHttpSession(), "/api/auth/login", input.put("password", "replacement demo password"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("같은 가입 또는 재설정 링크를 동시에 제출하면 하나만 성공한다")
    void confirm_consumesOneSubmission_whenSameLinkIsUsedConcurrently() throws Exception {
        // given
        var messages = captureMail();
        var input = json.createObjectNode().put("email", "parallel-confirm@example.test");
        change(new MockHttpSession(), "/api/auth/signup", input).andExpect(status().isAccepted());
        String signupToken = mailToken(messages);

        // when
        int[] signupStatuses = concurrentConfirm("/api/auth/email-verification/confirm",
                json.createObjectNode().put("token", signupToken).put("password", "initial password with spaces"));

        // then
        assertThat(signupStatuses).containsExactlyInAnyOrder(200, 400);
        long id = members.findByEmailLookup("parallel-confirm@example.test").orElseThrow().getId();

        // when
        change(new MockHttpSession(), "/api/auth/password-reset/request", input).andExpect(status().isAccepted());
        int[] resetStatuses = concurrentConfirm("/api/auth/password-reset/confirm", reset(mailToken(messages)));

        // then
        assertThat(resetStatuses).containsExactlyInAnyOrder(200, 400);
        assertThat(members.authVersion(id)).contains(1L);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"delete", "delete-unconnected", "replace", "reset"})
    @DisplayName("검증 도중 연결이나 인증이 바뀌면 후보 키가 저장되지 않는다")
    void connect_preservesCurrentState_whenCandidateVerificationFinishesLate(String changeKind) throws Exception {
        // given
        var messages = captureMail();
        var browser = new MockHttpSession();
        var otherBrowser = new MockHttpSession();
        String email = "pending-" + changeKind + "@example.test";
        long id = createVerified(browser, email, messages);
        change(otherBrowser, "/api/auth/login", json.createObjectNode().put("email", email)
                .put("password", "initial password with spaces")).andExpect(status().isOk());
        if (!changeKind.equals("delete-unconnected")) {
            mutation(browser, registration("initial-" + changeKind, "initial-secret")).andExpect(status().isOk());
        }
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(call -> {
            entered.countDown();
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            return null;
        }).when(verifier).verify(new Keys("late-" + changeKind, "late-secret"));
        var executor = Executors.newSingleThreadExecutor();

        try {
            var pending = executor.submit(() -> mutation(browser, registration("late-" + changeKind, "late-secret"))
                    .andReturn().getResponse().getStatus());
            assertThat(entered.await(10, TimeUnit.SECONDS)).isTrue();

            // when
            switch (changeKind) {
                case "delete", "delete-unconnected" -> change(otherBrowser, "/api/me/kiwoom-connection/disconnect",
                        json.createObjectNode().put("currentPassword", "initial password with spaces"))
                        .andExpect(status().isOk());
                case "replace" -> mutation(otherBrowser, registration("current-replace", "current-secret"))
                        .andExpect(status().isOk());
                case "reset" -> {
                    change(otherBrowser, "/api/auth/password-reset/request", json.createObjectNode().put("email", email))
                            .andExpect(status().isAccepted());
                    change(otherBrowser, "/api/auth/password-reset/confirm", reset(mailToken(messages)))
                            .andExpect(status().isOk());
                }
                default -> throw new AssertionError(changeKind);
            }
            release.countDown();

            // then
            assertThat(pending.get(10, TimeUnit.SECONDS)).isEqualTo(changeKind.equals("reset") ? 401 : 409);
            if (changeKind.startsWith("delete")) {
                assertThat(connections.findById(id)).isEmpty();
            } else {
                String expected = changeKind.equals("replace") ? "current-replace" : "initial-reset";
                assertThat(credentialProvider.getMemberCredential(id).appKey()).isEqualTo(expected);
            }
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"logout", "reset", "rotate", "expire"})
    @DisplayName("실제 로그인 세션의 권한·키가 바뀌면 이전 회원 SSE 대상으로 보호 데이터를 보내지 않는다")
    void detailStream_revokesPreviousOwner_whenSessionOrCredentialChanges(String changeKind) throws Exception {
        var messages = captureMail();
        var browser = new MockHttpSession();
        browser.setAttribute("testRemoteAddr", "192.0.2.121");
        String email = "sse-" + changeKind + "@example.test";
        long id = createVerified(browser, email, messages);
        mutation(browser, registration("sse-app-" + changeKind, "initial-secret")).andExpect(status().isOk());

        var security = (org.springframework.security.core.context.SecurityContext)
                browser.getAttribute("SPRING_SECURITY_CONTEXT");
        var request = org.mockito.Mockito.mock(jakarta.servlet.http.HttpServletRequest.class);
        when(request.getUserPrincipal()).thenReturn(security.getAuthentication());
        when(request.getParameter("stockDetail")).thenReturn("true");
        try (var queued = new QueuedMemberStream(streams, streamIdentity, request)) {
            var oldStream = queued.stream();
            sse.publishDetail(id, oldStream.id(), "stock-detail-quote",
                    java.util.Map.of("fixture", "old-secret-frame"), () -> true);

            switch (changeKind) {
                case "logout" -> change(browser, "/api/auth/logout", json.createObjectNode()).andExpect(status().isOk());
                case "reset" -> {
                    var resetBrowser = new MockHttpSession();
                    resetBrowser.setAttribute("testRemoteAddr", "192.0.2.121");
                    change(resetBrowser, "/api/auth/password-reset/request", json.createObjectNode().put("email", email))
                            .andExpect(status().isAccepted());
                    change(resetBrowser, "/api/auth/password-reset/confirm", reset(mailToken(messages)))
                            .andExpect(status().isOk());
                }
                case "rotate" -> mutation(browser, registration("sse-new-" + changeKind, "replacement-secret"))
                        .andExpect(status().isOk());
                case "expire" -> {
                    when(memberClock.instant()).thenReturn(START.plusSeconds(1800));
                    mvc.perform(get("/api/me/kiwoom-connection").session(browser)).andExpect(status().isUnauthorized());
                }
                default -> throw new AssertionError(changeKind);
            }

            assertThat(queued.allowWrites()).doesNotContain("old-secret-frame");
            assertThat(streams.currentMemberStream(id)).isNull();
        }
    }

    @Test
    @DisplayName("동시 보호 요청이 같은 만료 세션을 무효화해도 모두 로그인 오류를 받는다")
    void get_requiresLogin_whenTwoRequestsInvalidateTheSameSession() throws Exception {
        // given
        var invalidating = new CyclicBarrier(2);
        var browser = new MockHttpSession() {
            @Override
            public void invalidate() {
                try {
                    invalidating.await(5, TimeUnit.SECONDS);
                } catch (Exception failure) {
                    throw new AssertionError("Two requests did not reach session cleanup", failure);
                }
                synchronized (this) {
                    super.invalidate();
                }
            }
        };
        createVerified(browser, "same-expired-session@example.test", captureMail());
        when(memberClock.instant()).thenReturn(START.plusSeconds(1800));
        var executor = Executors.newFixedThreadPool(2);
        java.util.concurrent.Callable<Integer> request = () -> mvc.perform(get("/api/me/kiwoom-connection")
                .session(browser)).andExpect(jsonPath("$.error.code").value("AUTH_REQUIRED"))
                .andReturn().getResponse().getStatus();

        try {
            // when
            var first = executor.submit(request);
            var second = executor.submit(request);

            // then
            assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo(401);
            assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(401);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("메일 전달 실패와 존재하지 않는 계정의 재설정 접수 응답은 같다")
    void request_preservesPublicResponse_whenMailCannotBeDelivered() throws Exception {
        // given
        var messages = captureMail();
        var browser = new MockHttpSession();
        createVerified(browser, "mail-failure@example.test", messages);
        var attempted = new CountDownLatch(1);
        doAnswer(call -> {
            attempted.countDown();
            throw new IllegalStateException("local test mail failure");
        }).when(mail).send(anyString(), anyString(), anyString());

        // when
        String request = "/api/auth/password-reset/request";
        var known = change(browser, request, json.createObjectNode().put("email", "mail-failure@example.test"))
                .andExpect(status().isAccepted()).andReturn().getResponse();
        var unknown = change(browser, request, json.createObjectNode().put("email", "unknown-mail@example.test"))
                .andExpect(status().isAccepted()).andReturn().getResponse();

        // then
        assertThat(attempted.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(known.getContentAsString()).isEqualTo(unknown.getContentAsString());
    }

    @Test
    @DisplayName("재설정 메일의 요청 제한은 확인된 계정과 미등록 계정에 동일하게 적용된다")
    void request_returnsCommonRateLimit_whenKnownAndUnknownEmailsRetryTooSoon() throws Exception {
        // given
        var messages = captureMail();
        var browser = new MockHttpSession();
        String knownEmail = "rate-limited@example.test";
        createVerified(browser, knownEmail, messages);
        var known = json.createObjectNode().put("email", knownEmail);
        var unknown = json.createObjectNode().put("email", "rate-unknown@example.test");
        String request = "/api/auth/password-reset/request";
        change(browser, request, known).andExpect(status().isAccepted());
        change(browser, request, unknown).andExpect(status().isAccepted());

        // when
        var knownLimit = change(browser, request, known).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("AUTH_RATE_LIMIT")).andReturn().getResponse();
        var unknownLimit = change(browser, request, unknown).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("AUTH_RATE_LIMIT")).andReturn().getResponse();

        // then
        assertThat(knownLimit.getContentAsString()).isEqualTo(unknownLimit.getContentAsString());
        when(memberClock.instant()).thenReturn(START.plusSeconds(60));
        change(browser, request, known).andExpect(status().isAccepted());
        change(browser, request, unknown).andExpect(status().isAccepted());
    }

    private LinkedBlockingQueue<String> captureMail() {
        var messages = new LinkedBlockingQueue<String>();
        doAnswer(call -> {
            messages.add(call.getArgument(2));
            return null;
        }).when(mail).send(anyString(), anyString(), anyString());
        return messages;
    }

    private String mailToken(LinkedBlockingQueue<String> messages) throws InterruptedException {
        String message = messages.poll(5, TimeUnit.SECONDS);
        assertThat(message).contains("#token=");
        return message.split("#token=")[1];
    }

    private ObjectNode reset(String token) {
        return json.createObjectNode().put("token", token).put("newPassword", "replacement demo password");
    }

    private int[] concurrentConfirm(String path, ObjectNode input) throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var start = new CyclicBarrier(2);
        try {
            java.util.concurrent.Callable<Integer> submit = () -> {
                start.await(5, TimeUnit.SECONDS);
                return change(new MockHttpSession(), path, input).andReturn().getResponse().getStatus();
            };
            var first = executor.submit(submit);
            var second = executor.submit(submit);
            return new int[]{first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)};
        } finally {
            executor.shutdownNow();
        }
    }

    private long createVerified(MockHttpSession browser, String email, LinkedBlockingQueue<String> messages)
            throws Exception {
        ObjectNode input = json.createObjectNode().put("email", email);
        change(browser, "/api/auth/signup", input).andExpect(status().isAccepted());
        String link = messages.poll(5, TimeUnit.SECONDS);
        assertThat(link).contains("#token=");
        change(browser, "/api/auth/email-verification/confirm", json.createObjectNode()
                .put("token", link.split("#token=")[1]).put("password", "initial password with spaces"))
                .andExpect(status().isOk());
        var result = change(browser, "/api/auth/login", input.put("password", "initial password with spaces"))
                .andExpect(status().isOk()).andReturn();
        return json.readTree(result.getResponse().getContentAsString()).get("data").get("memberId").asLong();
    }

    private ObjectNode registration(String app, String secret) {
        return json.createObjectNode().put("appKey", app).put("secretKey", secret)
                .put("currentPassword", "initial password with spaces");
    }

    private org.springframework.test.web.servlet.ResultActions mutation(MockHttpSession session, ObjectNode body)
            throws Exception {
        return change(session, org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .put("/api/me/kiwoom-connection"), body);
    }

    private org.springframework.test.web.servlet.ResultActions change(MockHttpSession session, String path, ObjectNode body)
            throws Exception {
        return change(session, post(path), body);
    }

    private org.springframework.test.web.servlet.ResultActions change(MockHttpSession session,
            MockHttpServletRequestBuilder builder, ObjectNode body) throws Exception {
        var issued = mvc.perform(get("/api/auth/csrf").session(session))
                .andExpect(status().isOk()).andReturn();
        var data = json.readTree(issued.getResponse().getContentAsString()).get("data");
        Object remoteAddr = session.getAttribute("testRemoteAddr");
        if (remoteAddr instanceof String address) {
            builder.with(request -> {
                request.setRemoteAddr(address);
                return request;
            });
        }
        MockHttpServletRequestBuilder request = builder.session(session).contentType("application/json")
                .header(data.get("headerName").asText(), data.get("token").asText()).content(body.toString());
        return mvc.perform(request);
    }
}
