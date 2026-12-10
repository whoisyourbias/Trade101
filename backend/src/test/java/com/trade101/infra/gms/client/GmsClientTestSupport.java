package com.trade101.infra.gms.client;

import com.trade101.infra.gms.config.GmsConfig;
import com.trade101.infra.gms.config.GmsProperties;
import java.io.IOException;
import java.time.Duration;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import tools.jackson.databind.json.JsonMapper;

abstract class GmsClientTestSupport {
    static final String FAKE_KEY = "fake-gms-key-marker-7f3a";
    static final String SECRET_INPUT = "secret-input-marker-91bd";

    final MockWebServer server = new MockWebServer();
    final JsonMapper mapper = JsonMapper.builder().build();
    final GmsProperties properties = new GmsProperties();

    GmsClientTestSupport() throws IOException {
        server.start();
        // 테스트 서버는 HTTP이므로 기동 검증(afterPropertiesSet)을 거치지 않고 값을 직접 넣는다.
        properties.setBaseUrl(server.url("/v1").toString());
        properties.setApiKey(FAKE_KEY);
    }

    @AfterEach
    void stopServer() throws IOException {
        server.shutdown();
    }

    GmsTextClient client() {
        return new GmsTextClient(GmsConfig.createHttpClient(properties.getRequestTimeout()), mapper, properties);
    }

    void enqueueCompleted(String... texts) {
        var content = new StringBuilder();
        for (int i = 0; i < texts.length; i++) {
            if (i > 0) {
                content.append(',');
            }
            content.append("{\"type\":\"output_text\",\"text\":")
                    .append(mapper.writeValueAsString(texts[i]))
                    .append('}');
        }
        enqueueJson(200, """
                {"status":"completed","output":[
                  {"type":"reasoning","summary":[]},
                  {"type":"message","role":"assistant","content":[%s]}
                ]}
                """.formatted(content));
    }

    void enqueueJson(int status, String body) {
        server.enqueue(new MockResponse().setResponseCode(status)
                .setHeader("Content-Type", "application/json")
                .setBody(body));
    }

    void useTimeout(Duration timeout) {
        properties.setRequestTimeout(timeout);
    }
}
