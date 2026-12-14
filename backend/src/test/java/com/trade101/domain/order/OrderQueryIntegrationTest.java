package com.trade101.domain.order;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.trade101.domain.member.gateway.AuthMailGateway;
import com.trade101.domain.member.gateway.MemberCredentialProtection;
import com.trade101.domain.member.gateway.MemberCredentialProtection.Keys;
import com.trade101.domain.member.entity.MemberKiwoomConnection;
import com.trade101.domain.member.repository.MemberRepository;
import com.trade101.domain.member.repository.MemberKiwoomConnectionRepository;
import java.io.IOException;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import tools.jackson.databind.ObjectMapper;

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
class OrderQueryIntegrationTest {
    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");
    static final MockWebServer KIWOOM = new MockWebServer();
    static final String PASSWORD = "order query test password";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MemberRepository members;
    @Autowired MemberKiwoomConnectionRepository connections;
    @Autowired MemberCredentialProtection protection;
    @Autowired PasswordEncoder passwords;
    @Autowired TransactionTemplate transactions;
    @MockitoBean AuthMailGateway mail;
    @TestBean(name = "kiwoomMemberMockRestClient", methodName = "memberClient")
    RestClient memberHttp;

    static RestClient memberClient() throws IOException {
        KIWOOM.start();
        return RestClient.builder().baseUrl(KIWOOM.url("/").toString()).build();
    }

    @AfterAll
    static void closeServer() throws IOException {
        KIWOOM.shutdown();
    }

    @Test
    @DisplayName("실제 세션과 암호화된 회원 연결로 두 조회를 호출하고 회원별 토큰을 격리한다")
    void getOrders_isolatesMemberData_realSessionAndEncryptedConnection() throws Exception {
        // given
        var first = member("first-order@example.test", "first-order-app");
        var second = member("second-order@example.test", "second-order-app");
        // when
        for (var session : new MockHttpSession[]{first, second}) {
            String token = session == first ? "first-token" : "second-token";
            KIWOOM.enqueue(response("{\"return_code\":0,\"token_type\":\"bearer\",\"token\":\"" + token
                    + "\",\"expires_dt\":\"20990101120000\"}"));
            KIWOOM.enqueue(response("""
                    {"return_code":0,"oso":[{"ord_no":"0000037","orig_ord_no":"0000000",
                    "stk_cd":"005930","ord_qty":"0002","io_tp_nm":"+매수"}]}
                    """).addHeader("cont-yn", "Y").addHeader("next-key", "a+b/=="));
            var unfilled = mvc.perform(get("/api/me/orders/unfilled").session(session))
                    .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                    .andExpect(jsonPath("$.data.items[0].orderNumber").value("0000037"))
                    .andExpect(jsonPath("$.data.items[0].originalOrderNumber").value(org.hamcrest.Matchers.nullValue()))
                    .andExpect(jsonPath("$.data.items[0].orderQuantity").value(2))
                    .andExpect(jsonPath("$.data.items[0].side").value("BUY"))
                    .andExpect(jsonPath("$.data.hasMore").value(true))
                    .andExpect(jsonPath("$.data.nextCursor").value("a+b/==")).andReturn();
            assertThat(unfilled.getResponse().getContentAsString()).doesNotContain("acnt_no", "appKey", "token", "memberId");

            KIWOOM.enqueue(response("{\"return_code\":0,\"cntr\":[{}]}"));
            var executions = mvc.perform(get("/api/me/orders/executions").session(session).param("side", "SELL"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.hasMore").value(false))
                    .andExpect(jsonPath("$.data.items[0].filledQuantity").value(org.hamcrest.Matchers.nullValue()))
                    .andExpect(jsonPath("$.data.items[0].cumulativeFilledAmount").doesNotExist()).andReturn();
            assertThat(json.readTree(executions.getResponse().getContentAsString()).at("/data/items/0").size()).isEqualTo(14);

            // then
            var oauth = KIWOOM.takeRequest(5, TimeUnit.SECONDS);
            assertThat(oauth).isNotNull();
            assertThat(oauth.getPath()).isEqualTo("/oauth2/token");
            assertThat(json.readTree(oauth.getBody().readUtf8()).get("appkey").asText())
                    .isEqualTo(session == first ? "first-order-app" : "second-order-app");
            for (String apiId : new String[]{"ka10075", "ka10076"}) {
                var request = KIWOOM.takeRequest(5, TimeUnit.SECONDS);
                assertThat(request).isNotNull();
                assertThat(request.getPath()).isEqualTo("/api/dostk/acnt");
                assertThat(request.getHeader("api-id")).isEqualTo(apiId);
                assertThat(request.getHeader("Authorization")).isEqualTo("Bearer " + token);
            }
        }
        int sent = KIWOOM.getRequestCount();
        for (String kind : new String[]{"unfilled", "executions"}) {
            mvc.perform(get("/api/me/orders/" + kind).session(first).param("side", "UNKNOWN"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
        }
        assertThat(KIWOOM.getRequestCount()).isEqualTo(sent);
    }

    private MockResponse response(String body) {
        return new MockResponse().setHeader("Content-Type", "application/json").setBody(body);
    }

    private MockHttpSession member(String email, String appKey) throws Exception {
        String hash = passwords.encode(PASSWORD);
        transactions.executeWithoutResult(status -> {
            members.createPending(email, email);
            var member = members.lockByEmail(email).orElseThrow();
            member.verify(hash, Instant.now());
            member.advanceConnection();
            var encrypted = protection.protect(member.getId(), new Keys(appKey, "test-secret"));
            var connection = new MemberKiwoomConnection(member.getId());
            connection.replace(protection.fingerprint(appKey), encrypted.ciphertext(), encrypted.nonce(),
                    encrypted.keyId(), Instant.now());
            connections.save(connection);
        });
        var browser = new MockHttpSession();
        var csrf = mvc.perform(get("/api/auth/csrf").session(browser)).andExpect(status().isOk()).andReturn();
        var data = json.readTree(csrf.getResponse().getContentAsString()).get("data");
        mvc.perform(post("/api/auth/login").session(browser).contentType("application/json")
                .header(data.get("headerName").asText(), data.get("token").asText())
                .content(json.createObjectNode().put("email", email).put("password", PASSWORD).toString()))
                .andExpect(status().isOk());
        return browser;
    }
}
