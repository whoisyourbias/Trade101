package com.trade101.infra.kiwoom;

import com.trade101.infra.kiwoom.auth.KiwoomAuthApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomTokenProvider;
import com.trade101.infra.kiwoom.client.KiwoomPage;
import com.trade101.infra.kiwoom.client.KiwoomRateLimiter;
import com.trade101.infra.kiwoom.client.KiwoomRestClient;
import com.trade101.infra.kiwoom.support.KiwoomStubServer;
import com.trade101.infra.kiwoom.support.KiwoomTestTime;
import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

abstract class KiwoomBusinessTestSupport {
    final KiwoomTestTime time = new KiwoomTestTime(Instant.EPOCH);
    final KiwoomStubServer server = new KiwoomStubServer(time::nanoTime);
    final KiwoomCredential credential = new KiwoomCredential("app", "secret");
    final RestClient http = RestClient.builder()
            .baseUrl(server.baseUrl())
            .requestFactory(new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1).build())).build();
    final JsonMapper mapper = JsonMapper.builder().build();
    final KiwoomRateLimiter limiter = new KiwoomRateLimiter(time::nanoTime, time::advance);
    final KiwoomTokenProvider tokens = new KiwoomTokenProvider(new KiwoomAuthApi(http, limiter, mapper), time);
    KiwoomRestClient client = new KiwoomRestClient(http, limiter, mapper, tokens);

    KiwoomBusinessTestSupport() throws IOException {}

    @AfterEach
    void stopServer() {
        server.close();
    }

    void enqueueToken(String value) {
        server.enqueue(200, """
                {"return_code":0,"token_type":"bearer","token":"%s","expires_dt":"20261205120000"}
                """.formatted(value), Duration.ZERO);
    }

    KiwoomPage post() {
        return post(credential, null);
    }

    KiwoomPage post(KiwoomCredential key, String cursor) {
        return client.post(key, "/api/dostk/stkinfo", "ka10001", Map.of("stk_cd", "005930"),
                Optional.ofNullable(cursor));
    }
}
