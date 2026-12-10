package com.trade101.infra.gms.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.trade101.infra.gms.error.GmsException;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Stream;
import okhttp3.mockwebserver.MockResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class GmsSecretExposureTest extends GmsClientTestSupport {

    GmsSecretExposureTest() throws IOException {}

    static Stream<Arguments> failures() {
        Consumer<GmsSecretExposureTest> unauthorized = test -> test.enqueueEchoing(401);
        Consumer<GmsSecretExposureTest> limited = test -> test.enqueueEchoing(429);
        Consumer<GmsSecretExposureTest> outage = test -> test.enqueueEchoing(500);
        Consumer<GmsSecretExposureTest> invalid = test -> test.enqueueJson(200, "not json " + SECRET_INPUT + FAKE_KEY);
        Consumer<GmsSecretExposureTest> timeout = test -> {
            test.useTimeout(Duration.ofMillis(200));
            test.server.enqueue(new MockResponse().setResponseCode(200).setBody(SECRET_INPUT)
                    .setHeadersDelay(1, TimeUnit.SECONDS));
        };
        return Stream.of(
                Arguments.of("401", unauthorized),
                Arguments.of("429", limited),
                Arguments.of("500", outage),
                Arguments.of("비정상 응답", invalid),
                Arguments.of("시간 초과", timeout));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("failures")
    @DisplayName("실패해도 로그와 예외 메시지에 키, 입력 원문, 응답 본문이 남지 않는다")
    void generate_hidesSecrets_failureOccurs(String scenario, Consumer<GmsSecretExposureTest> arrange,
                                             CapturedOutput output) {
        // given
        arrange.accept(this);

        // when
        var failure = catchThrowableOfType(GmsException.class, () -> client().generate(SECRET_INPUT));

        // then
        assertThat(output.getAll()).contains("GMS text generation failed")
                .doesNotContain(FAKE_KEY).doesNotContain(SECRET_INPUT);
        assertThat(failure.getMessage()).doesNotContain(FAKE_KEY).doesNotContain(SECRET_INPUT);
        assertThat(failure.toString()).doesNotContain(FAKE_KEY).doesNotContain(SECRET_INPUT);
    }

    // 공급자가 요청 내용을 오류 본문에 되돌려주는 경우를 흉내 낸다.
    private void enqueueEchoing(int status) {
        enqueueJson(status, "{\"error\":{\"message\":\"" + SECRET_INPUT + " " + FAKE_KEY + "\"}}");
    }
}
