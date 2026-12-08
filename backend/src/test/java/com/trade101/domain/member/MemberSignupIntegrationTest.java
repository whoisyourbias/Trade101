package com.trade101.domain.member;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.trade101.domain.member.gateway.AuthMailGateway;
import com.trade101.domain.member.gateway.KiwoomCredentialVerifier;
import com.trade101.domain.member.gateway.MemberCredentialProtection.Keys;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.domain.member.repository.MemberKiwoomConnectionRepository;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.CyclicBarrier;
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
        MockHttpServletRequestBuilder request = builder.session(session).contentType("application/json")
                .header(data.get("headerName").asText(), data.get("token").asText()).content(body.toString());
        return mvc.perform(request);
    }
}
