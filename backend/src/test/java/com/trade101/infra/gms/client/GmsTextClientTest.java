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
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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

    @Test
    @DisplayName("구조화 요청은 지시문과 엄격한 JSON 스키마를 보내고 응답을 record로 변환한다")
    void generateStructured_returnsTypedResponse_completedJson() throws Exception {
        // given
        enqueueCompleted("{\"summary\":\"거래량을 확인해요.\"}");
        var structured = structured("규칙", "데이터", 40000);

        // when
        var answer = client().generateStructured(structured, StructuredAnswer.class);

        // then
        assertThat(answer.summary()).isEqualTo("거래량을 확인해요.");
        assertThat(server.getRequestCount()).isOne();
        var request = server.takeRequest();
        assertThat(request.getMethod()).isEqualTo("POST");
        assertThat(request.getPath()).isEqualTo("/v1/responses");
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer " + FAKE_KEY);
        assertThat(request.getHeader("Content-Type")).startsWith("application/json");
        JsonNode body = mapper.readTree(request.getBody().readUtf8());
        assertThat(body.path("model").asString()).isEqualTo(properties.getModel());
        assertThat(body.path("instructions").asString()).isEqualTo(structured.instructions());
        assertThat(body.path("input").asString()).isEqualTo(structured.input());
        assertThat(body.path("store").asBoolean()).isFalse();
        assertThat(body.at("/text/format/type").asString()).isEqualTo("json_schema");
        assertThat(body.at("/text/format/name").asString()).isEqualTo(structured.schemaName());
        assertThat(body.at("/text/format/strict").asBoolean()).isTrue();
        assertThat(body.at("/text/format/schema")).isEqualTo(structured.jsonSchema());
    }

    @ParameterizedTest
    @CsvSource({"4000, true", "3999, false"})
    @DisplayName("지시문과 입력의 코드 포인트 합계가 상한과 같으면 보내고 한 자 초과하면 보내지 않는다")
    void generateStructured_checksCombinedCodePoints_boundaryLimit(int limit, boolean allowed) {
        // given
        var request = structured("규칙😀", "가".repeat(3996) + "😀", limit);
        enqueueCompleted("{\"summary\":\"ok\"}");

        // when
        var failure = org.assertj.core.api.Assertions.catchThrowable(() ->
                client().generateStructured(request, StructuredAnswer.class));

        // then
        if (allowed) {
            assertThat(failure).isNull();
            assertThat(server.getRequestCount()).isOne();
        } else {
            assertThat(failure).isInstanceOf(GmsException.class);
            assertThat(((GmsException) failure).getFailureType()).isEqualTo(GmsFailureType.INPUT_TOO_LONG);
            assertThat(server.getRequestCount()).isZero();
        }
    }

    @Test
    @DisplayName("구조화 호출의 상한은 기존 기본 상한 4000자와 독립적이다")
    void generateStructured_usesCallLimit_inputBeyondDefault() {
        // given
        var request = structured("규칙", "가".repeat(4001), 40000);
        enqueueCompleted("{\"summary\":\"ok\"}");

        // when
        var answer = client().generateStructured(request, StructuredAnswer.class);
        var failure = catchThrowableOfType(GmsException.class, () -> client().generate(request.input()));

        // then
        assertThat(answer.summary()).isEqualTo("ok");
        assertThat(properties.getMaxInputLength()).isEqualTo(4000);
        assertThat(failure.getFailureType()).isEqualTo(GmsFailureType.INPUT_TOO_LONG);
        assertThat(server.getRequestCount()).isOne();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "\n\t"})
    @DisplayName("지시문이나 입력이 비어 있으면 구조화 외부 요청을 보내지 않는다")
    void generateStructured_rejectsBlankText_missingInstructionsOrInput(String blank) {
        // given
        var missingInstructions = structured(blank, "데이터", 40000);
        var missingInput = structured("규칙", blank, 40000);

        // when
        var instructionsFailure = catchThrowableOfType(GmsException.class, () ->
                client().generateStructured(missingInstructions, StructuredAnswer.class));
        var inputFailure = catchThrowableOfType(GmsException.class, () ->
                client().generateStructured(missingInput, StructuredAnswer.class));

        // then
        assertThat(instructionsFailure.getFailureType()).isEqualTo(GmsFailureType.INVALID_INPUT);
        assertThat(inputFailure.getFailureType()).isEqualTo(GmsFailureType.INVALID_INPUT);
        assertThat(server.getRequestCount()).isZero();
    }

    @Test
    @DisplayName("구조화 호출도 입력 검증 전에 설정 누락을 분류한다")
    void generateStructured_checksConfigurationFirst_missingKeyAndInput() {
        // given
        properties.setApiKey(null);
        var request = structured(" ", " ", 40000);

        // when
        var failure = catchThrowableOfType(GmsException.class, () ->
                client().generateStructured(request, StructuredAnswer.class));

        // then
        assertThat(failure.getFailureType()).isEqualTo(GmsFailureType.CONFIGURATION_MISSING);
        assertThat(server.getRequestCount()).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{broken", "{\"summary\":{\"secret\":true}}", "null", "[]"})
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("JSON 파싱·타입 변환 실패는 원문이나 원인 예외 없이 비정상 응답으로 처리한다")
    void generateStructured_hidesResponse_invalidJsonOrType(String text, CapturedOutput output) {
        // given
        enqueueCompleted(text);
        var request = structured("secret-instructions-marker", SECRET_INPUT, 40000);

        // when
        var failure = catchThrowableOfType(GmsException.class, () ->
                client().generateStructured(request, StructuredAnswer.class));

        // then
        assertThat(failure.getFailureType()).isEqualTo(GmsFailureType.INVALID_RESPONSE);
        assertThat(failure.getCause()).isNull();
        assertThat(failure.getSuppressed()).isEmpty();
        assertThat(failure.toString()).doesNotContain(text, SECRET_INPUT, FAKE_KEY, request.instructions());
        assertThat(output.getAll()).contains("GMS structured generation failed")
                .doesNotContain(text, SECRET_INPUT, FAKE_KEY, request.instructions());
        assertThat(server.getRequestCount()).isOne();
    }

    @ParameterizedTest
    @CsvSource({"401, AUTHENTICATION_FAILED", "429, RATE_LIMITED", "400, PROVIDER_FAILURE", "500, PROVIDER_FAILURE"})
    @DisplayName("구조화 호출도 HTTP 오류를 기존 분류로 처리하고 재시도하지 않는다")
    void generateStructured_classifiesFailure_errorStatus(int status, GmsFailureType expected) {
        // given
        enqueueJson(status, "secret-provider-response");
        var request = structured("규칙", "데이터", 40000);

        // when
        var failure = catchThrowableOfType(GmsException.class, () ->
                client().generateStructured(request, StructuredAnswer.class));

        // then
        assertThat(failure.getFailureType()).isEqualTo(expected);
        assertThat(failure.getHttpStatus()).hasValue(status);
        assertThat(server.getRequestCount()).isOne();
    }

    private GmsStructuredRequest structured(String instructions, String input, int maxInputLength) {
        return new GmsStructuredRequest(instructions, input, "test_answer", mapper.readTree("""
                {"type":"object","additionalProperties":false,"required":["summary"],
                 "properties":{"summary":{"type":"string"}}}
                """), maxInputLength);
    }

    record StructuredAnswer(String summary) {}

}
