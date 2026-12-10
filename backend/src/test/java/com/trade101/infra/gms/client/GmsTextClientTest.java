package com.trade101.infra.gms.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.trade101.infra.gms.error.GmsException;
import com.trade101.infra.gms.error.GmsFailureType;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import tools.jackson.databind.JsonNode;

class GmsTextClientTest extends GmsClientTestSupport {

    GmsTextClientTest() throws IOException {}

    // --- US1: 정상 생성 ---

    @Test
    @DisplayName("정상 응답이면 Responses 형식으로 한 번 요청하고 생성 텍스트를 돌려준다")
    void generate_returnsGeneratedText_completedResponse() throws Exception {
        // given
        enqueueCompleted("거래량은 ", "거래된 주식 수다.");

        // when
        String text = client().generate("거래량이 뭐야?");

        // then
        assertThat(text).isEqualTo("거래량은 거래된 주식 수다.");
        assertThat(server.getRequestCount()).isEqualTo(1);
        var request = server.takeRequest();
        assertThat(request.getMethod()).isEqualTo("POST");
        assertThat(request.getPath()).isEqualTo("/v1/responses");
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer " + FAKE_KEY);
        assertThat(request.getHeader("Content-Type")).startsWith("application/json");
        JsonNode body = mapper.readTree(request.getBody().readUtf8());
        assertThat(body.get("model").asString()).isEqualTo("gpt-6-luna");
        assertThat(body.get("input").asString()).isEqualTo("거래량이 뭐야?");
        assertThat(body.get("store").asBoolean()).isFalse();
    }

    // --- US1: 입력 검증 ---

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "\n\t "})
    @DisplayName("비어 있거나 공백뿐인 입력은 GMS에 요청하지 않고 입력 오류로 끝낸다")
    void generate_throwsInvalidInput_blankInput(String input) {
        // given
        var client = client();

        // when
        var failure = catchThrowableOfType(GmsException.class, () -> client.generate(input));

        // then
        assertThat(failure.getFailureType()).isEqualTo(GmsFailureType.INVALID_INPUT);
        assertThat(server.getRequestCount()).isZero();
    }

    @Test
    @DisplayName("코드 포인트 수가 상한을 넘으면 GMS에 요청하지 않고 길이 초과로 끝낸다")
    void generate_throwsInputTooLong_inputOverLimit() {
        // given
        String input = "가".repeat(3999) + "😀😀";

        // when
        var failure = catchThrowableOfType(GmsException.class, () -> client().generate(input));

        // then
        assertThat(failure.getFailureType()).isEqualTo(GmsFailureType.INPUT_TOO_LONG);
        assertThat(server.getRequestCount()).isZero();
    }

    @Test
    @DisplayName("코드 포인트 수가 상한과 같으면 보충 평면 문자가 있어도 요청한다")
    void generate_sendsRequest_inputExactlyAtLimit() {
        // given
        String input = "가".repeat(3999) + "😀";
        enqueueCompleted("ok");

        // when
        String text = client().generate(input);

        // then
        assertThat(input.length()).isEqualTo(4001);
        assertThat(text).isEqualTo("ok");
        assertThat(server.getRequestCount()).isEqualTo(1);
    }

    // --- US3: 설정 누락 ---

    @Test
    @DisplayName("키가 없으면 입력과 무관하게 GMS에 요청하지 않고 설정 오류로 끝낸다")
    void generate_throwsConfigurationMissing_apiKeyMissing() {
        // given
        properties.setApiKey("");

        // when
        var failure = catchThrowableOfType(GmsException.class, () -> client().generate(" "));

        // then
        assertThat(failure.getFailureType()).isEqualTo(GmsFailureType.CONFIGURATION_MISSING);
        assertThat(server.getRequestCount()).isZero();
    }

    @Test
    @DisplayName("모델이 없으면 GMS에 요청하지 않고 설정 오류로 끝낸다")
    void generate_throwsConfigurationMissing_modelMissing() {
        // given
        properties.setModel(null);

        // when
        var failure = catchThrowableOfType(GmsException.class, () -> client().generate("질문"));

        // then
        assertThat(failure.getFailureType()).isEqualTo(GmsFailureType.CONFIGURATION_MISSING);
        assertThat(server.getRequestCount()).isZero();
    }

    // --- US2: 상태 코드 분류 ---

    @ParameterizedTest
    @CsvSource({
            "401, AUTHENTICATION_FAILED",
            "403, AUTHENTICATION_FAILED",
            "402, RATE_LIMITED",
            "429, RATE_LIMITED",
            "500, PROVIDER_FAILURE",
            "503, PROVIDER_FAILURE",
            "400, PROVIDER_FAILURE",
            "404, PROVIDER_FAILURE"
    })
    @DisplayName("오류 상태 코드는 실패 유형으로 분류하고 재시도하지 않는다")
    void generate_classifiesFailure_errorStatus(int status, GmsFailureType expected) {
        // given
        enqueueJson(status, "{\"error\":{\"message\":\"upstream detail\"}}");
        enqueueCompleted("재시도되면 안 됨");

        // when
        var failure = catchThrowableOfType(GmsException.class, () -> client().generate("질문"));

        // then
        assertThat(failure.getFailureType()).isEqualTo(expected);
        assertThat(failure.getHttpStatus()).hasValue(status);
        assertThat(failure.getMessage()).doesNotContain("upstream detail");
        assertThat(server.getRequestCount()).isEqualTo(1);
    }

    // --- US2: 시간 초과·연결 실패 ---

    @Test
    @DisplayName("응답 헤더가 제한 시간을 넘기면 시간 초과로 끝낸다")
    void generate_throwsTimeout_headersDelayed() {
        // given
        useTimeout(Duration.ofMillis(300));
        server.enqueue(new MockResponse().setResponseCode(200).setBody("{}")
                .setHeadersDelay(2, TimeUnit.SECONDS));

        // when
        var failure = catchThrowableOfType(GmsException.class, () -> client().generate("질문"));

        // then
        assertThat(failure.getFailureType()).isEqualTo(GmsFailureType.TIMEOUT);
        assertThat(failure.getHttpStatus()).isEmpty();
        assertThat(server.getRequestCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("헤더는 바로 와도 본문이 제한 시간을 넘기면 제한 시간 안에 시간 초과로 끝낸다")
    void generate_throwsTimeoutWithinDeadline_bodyDelayed() {
        // given
        useTimeout(Duration.ofMillis(300));
        server.enqueue(new MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"status\":\"completed\",\"output\":[]}")
                .setBodyDelay(3, TimeUnit.SECONDS));
        long started = System.nanoTime();

        // when
        var failure = catchThrowableOfType(GmsException.class, () -> client().generate("질문"));

        // then
        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        assertThat(failure.getFailureType()).isEqualTo(GmsFailureType.TIMEOUT);
        assertThat(elapsedMillis).isLessThan(1300);
    }

    @Test
    @DisplayName("연결 제한 시간 초과는 시간 초과로 분류한다")
    void generate_throwsTimeout_connectTimedOut() {
        // given
        HttpClient http = Mockito.mock(HttpClient.class);
        Mockito.when(http.sendAsync(Mockito.any(HttpRequest.class), Mockito.<HttpResponse.BodyHandler<byte[]>>any()))
                .thenReturn(CompletableFuture.failedFuture(new HttpConnectTimeoutException("connect timed out")));
        var client = new GmsTextClient(http, mapper, properties);

        // when
        var failure = catchThrowableOfType(GmsException.class, () -> client.generate("질문"));

        // then
        assertThat(failure.getFailureType()).isEqualTo(GmsFailureType.TIMEOUT);
        assertThat(failure.getHttpStatus()).isEmpty();
    }

    @Test
    @DisplayName("연결이 거부되면 공급자 장애로 분류한다")
    void generate_throwsProviderFailure_connectionRefused() throws IOException {
        // given
        int closedPort;
        try (var socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        properties.setBaseUrl("http://127.0.0.1:" + closedPort + "/v1");

        // when
        var failure = catchThrowableOfType(GmsException.class, () -> client().generate("질문"));

        // then
        assertThat(failure.getFailureType()).isEqualTo(GmsFailureType.PROVIDER_FAILURE);
        assertThat(failure.getHttpStatus()).isEmpty();
    }

    // --- US2: 비정상 응답 ---

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"  \"}]}]}",
            "{\"status\":\"completed\"}",
            "{\"status\":\"incomplete\",\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"부분\"}]}]}",
            "not json"
    })
    @DisplayName("성공 상태여도 텍스트가 없거나 해석할 수 없으면 비정상 응답으로 끝낸다")
    void generate_throwsInvalidResponse_unusableSuccessBody(String body) {
        // given
        enqueueJson(200, body);

        // when
        var failure = catchThrowableOfType(GmsException.class, () -> client().generate("질문"));

        // then
        assertThat(failure.getFailureType()).isEqualTo(GmsFailureType.INVALID_RESPONSE);
        assertThat(server.getRequestCount()).isEqualTo(1);
    }
}
