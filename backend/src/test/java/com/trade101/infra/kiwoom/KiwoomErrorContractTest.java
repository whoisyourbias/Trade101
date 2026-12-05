package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.trade101.global.error.ErrorCode;
import com.trade101.global.error.GlobalExceptionHandler;
import com.trade101.global.response.ApiResponse;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@ExtendWith(OutputCaptureExtension.class)
class KiwoomErrorContractTest extends KiwoomBusinessTestSupport {
    private static final String APP_KEY = "contract-test-app-key";
    private static final String SECRET_KEY = "contract-test-secret-key";
    private static final String TOKEN = "contract-test-access-token";
    private static final String SECRETS = String.join(" ", APP_KEY, SECRET_KEY, TOKEN);

    private final KiwoomCredential testCredential = new KiwoomCredential(APP_KEY, SECRET_KEY);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new LookupController())
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    KiwoomErrorContractTest() throws IOException {}

    @ParameterizedTest
    @CsvSource({
            "200,8001,KIWOOM_CREDENTIAL_INVALID",
            "200,8002,KIWOOM_CREDENTIAL_INVALID",
            "200,8050,KIWOOM_IP_UNREGISTERED",
            "200,1700,KIWOOM_RATE_LIMIT",
            "200,1701,KIWOOM_RATE_LIMIT",
            "200,1702,KIWOOM_RATE_LIMIT",
            "200,1902,INVALID_INPUT",
            "200,1903,INVALID_INPUT",
            "200,9999,KIWOOM_UPSTREAM_ERROR",
            "403,8050,KIWOOM_IP_UNREGISTERED",
            "503,0,KIWOOM_UPSTREAM_ERROR"
    })
    void mapsBusinessErrorsWithoutExposingUpstreamMessage(
            int httpStatus, int returnCode, ErrorCode expected, CapturedOutput output) throws Exception {
        enqueueToken(TOKEN);
        server.enqueue(httpStatus, errorBody(returnCode), Duration.ZERO);

        assertPublicFailure(expected, output);
        assertPaths("/oauth2/token", "/api/dostk/stkinfo");
    }

    @Test
    void invalidTokenRetriesOnceAndReportsPublicFailure(CapturedOutput output) throws Exception {
        enqueueToken(TOKEN);
        server.enqueue(200, errorBody(8005), Duration.ZERO);
        enqueueToken(TOKEN);
        server.enqueue(200, errorBody(8005), Duration.ZERO);

        assertPublicFailure(ErrorCode.KIWOOM_UPSTREAM_ERROR, output);
        assertPaths("/oauth2/token", "/api/dostk/stkinfo", "/oauth2/token", "/api/dostk/stkinfo");
    }

    @ParameterizedTest
    @CsvSource({
            "200,8001,KIWOOM_CREDENTIAL_INVALID",
            "401,8002,KIWOOM_CREDENTIAL_INVALID",
            "200,8005,KIWOOM_UPSTREAM_ERROR",
            "503,0,KIWOOM_UPSTREAM_ERROR"
    })
    void mapsIssuanceFailureWithoutSendingBusinessRequest(
            int httpStatus, int returnCode, ErrorCode expected, CapturedOutput output) throws Exception {
        server.enqueue(httpStatus, errorBody(returnCode), Duration.ZERO);

        assertPublicFailure(expected, output);
        assertPaths("/oauth2/token");
    }

    @ParameterizedTest
    @CsvSource({
            "true,syntax",
            "false,syntax",
            "true,missing-code",
            "false,missing-code",
            "true,string-code",
            "false,string-code",
            "false,overflow"
    })
    void sanitizesInvalidResponseBodies(boolean authFailure, String scenario, CapturedOutput output) throws Exception {
        if (!authFailure) {
            enqueueToken(TOKEN);
        }
        String body = switch (scenario) {
            case "syntax" -> "{\"return_msg\":\"" + SECRETS + "\",";
            case "missing-code" -> "{\"return_msg\":\"" + SECRETS + "\"}";
            case "string-code" -> "{\"return_code\":\"0\",\"return_msg\":\"" + SECRETS + "\"}";
            case "overflow" -> "{\"return_code\":4294967296,\"return_msg\":\"" + SECRETS + "\"}";
            default -> throw new IllegalArgumentException(scenario);
        };
        server.enqueue(200, body, Duration.ZERO);

        assertPublicFailure(ErrorCode.KIWOOM_UPSTREAM_ERROR, output);
        if (authFailure) {
            assertPaths("/oauth2/token");
        } else {
            assertPaths("/oauth2/token", "/api/dostk/stkinfo");
        }
    }

    @Test
    void successfulIssuanceAndLookupExposeOnlyThePublicResult(CapturedOutput output) throws Exception {
        enqueueToken(TOKEN);
        server.enqueue(200, """
                {"return_code":0,"cur_prc":"+181400","return_msg":"%s"}
                """.formatted(SECRETS), Duration.ZERO);

        var response = mvc.perform(get("/test/stock"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data").value("+181400"))
                .andReturn().getResponse();
        assertNoExposedSecrets(output, response.getContentAsString());
        assertPaths("/oauth2/token", "/api/dostk/stkinfo");
        var requests = server.requests();
        assertThat(mapper.readTree(requests.get(0).body()).path("appkey").stringValue()).isEqualTo(APP_KEY);
        assertThat(mapper.readTree(requests.get(0).body()).path("secretkey").stringValue()).isEqualTo(SECRET_KEY);
        assertThat(requests.get(1).headers().getFirst("Authorization")).isEqualTo("Bearer " + TOKEN);
    }

    private void assertPublicFailure(ErrorCode expected, CapturedOutput output) throws Exception {
        var response = mvc.perform(get("/test/stock"))
                .andExpect(status().is(expected.getStatus().value()))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data").value(nullValue()))
                .andExpect(jsonPath("$.error.code").value(expected.name()))
                .andExpect(jsonPath("$.error.message").value(expected.getMessage()))
                .andReturn().getResponse();
        assertNoExposedSecrets(output, response.getContentAsString());
    }

    private void assertPaths(String... paths) {
        assertThat(server.requests()).extracting(request -> request.path()).containsExactly(paths);
    }

    private static void assertNoExposedSecrets(CapturedOutput output, String response) {
        for (String surface : List.of(output.getAll(), response)) {
            assertThat(surface).doesNotContain(APP_KEY, SECRET_KEY, TOKEN);
        }
    }

    private static String errorBody(int code) {
        return """
                {"return_code":%d,"return_msg":"%s"}
                """.formatted(code, SECRETS);
    }

    @RestController
    class LookupController {
        @GetMapping("/test/stock")
        ApiResponse<String> lookup() {
            return ApiResponse.ok(post(testCredential, null).body().path("cur_prc").stringValue());
        }
    }
}
