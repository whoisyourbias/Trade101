package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.trade101.domain.order.gateway.OrderGateway.*;
import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.adapter.KiwoomOrderAdapter;
import com.trade101.infra.kiwoom.api.order.KiwoomOrderApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredential.MemberScope;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.client.KiwoomResponse.OrderResponse;
import java.io.IOException;
import java.time.Duration;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class KiwoomOrderAdapterTest extends KiwoomBusinessTestSupport {
    final KiwoomCredentialProvider credentials = mock(KiwoomCredentialProvider.class);
    final KiwoomOrderAdapter adapter = new KiwoomOrderAdapter(credentials, new KiwoomOrderApi(client));

    KiwoomOrderAdapterTest() throws IOException {}

    @ParameterizedTest
    @CsvSource({"2, [1517:입력 오류], INVALID_INPUT", "7, [1902:종목 없음], INVALID_INPUT",
            "20, [2000](RC4058:장종료), ORDER_MARKET_CLOSED", "20, [2000](RC4010:영업일 아님), ORDER_MARKET_CLOSED",
            "20, [2000](RC4027:가격), ORDER_REJECTED",
            "20, [2000](800033:수량), ORDER_REJECTED", "20, [2000](RC4025:증거금), ORDER_REJECTED"})
    @DisplayName("관찰된 일곱 조합만 명시적 거절로 판정한다")
    void classify_returnsRejected_observedCombination(int code, String message, ErrorCode error) {
        // given
        var response = new OrderResponse(200, mapper.readTree("{\"return_code\":" + code
                + ",\"return_msg\":\"" + message + "\"}"));
        // when
        var result = adapter.classify(response);
        // then
        assertThat(result).isEqualTo(new Rejected(error));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"return_code\":20,\"return_msg\":\"[2000](UNKNOWN:오류)\"}",
            "{\"return_code\":2,\"return_msg\":\"[1902:종목 없음]\"}",
            "{\"return_code\":2,\"return_msg\":\"[1517:입력][1517:중복]\"}",
            "{\"return_code\":20,\"return_msg\":\"[2000](RC4025:증거금)\",\"ord_no\":\"0000000\"}",
            "{\"return_code\":20,\"return_msg\":\"[2000](RC4025:증거금)(RC4058:장종료)\"}",
            "{\"return_code\":20,\"return_msg\":\"[2000](RC4010:영업일 아님)\",\"ord_no\":\"0000000\"}",
            "{\"return_code\":20,\"return_msg\":\"[2000](RC4010:영업일 아님)(RC4058:장종료)\"}",
            "{\"return_code\":2,\"return_msg\":\"[2000](RC4010:영업일 아님)\"}",
            "{\"return_code\":2,\"return_msg\":\"[1517:입력](RC4025:증거금)\"}",
            "{\"return_code\":0}", "{\"return_code\":0,\"ord_no\":12}",
            "{\"return_code\":\"0\",\"ord_no\":\"001\"}"})
    @DisplayName("미등록 조합과 모순된 응답을 결과 미확인으로 분류한다")
    void classify_returnsUnknown_ambiguousResponse(String body) {
        // given
        var response = new OrderResponse(200, mapper.readTree(body));
        // when
        var result = adapter.classify(response);
        // then
        assertThat(result).isInstanceOf(Unknown.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"BUY", "SELL"})
    @DisplayName("실제 주문 거절 응답의 코드와 사유를 WARN 로그에 기록한다")
    void placeOrder_logsRejected_kiwoomResponse(String action, CapturedOutput output) {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        enqueueToken("member-token");
        server.enqueue(200, "{\"return_code\":20,\"return_msg\":\"[2000](RC4058:장종료)\"}", Duration.ZERO);

        // when
        var result = adapter.placeOrder(7L, new Command(action, "005930", "MARKET", 1, null));

        // then
        assertThat(result).isEqualTo(new Rejected(ErrorCode.ORDER_MARKET_CLOSED));
        assertThat(output.getAll()).containsPattern("(?m)WARN .*키움 주문 거절")
                .contains("action=" + action + " stockCode=005930", "return_code=20 return_msg=[2000](RC4058:장종료)");
    }

    @Test
    @DisplayName("거절 메시지는 키와 토큰 및 계좌번호를 가리고 원래 응답으로 판정한다")
    void placeOrder_masksSensitiveMessage_rejectedResponse(CapturedOutput output) {
        // given
        var privateCredential = new KiwoomCredential("private-appkey", "private-secretkey");
        when(credentials.getMemberCredential(7L)).thenReturn(privateCredential);
        enqueueToken("private-token");
        server.enqueue(200, """
                {"return_code":20,"return_msg":"[2000](RC4058:장종료 private-appkey private-secretkey private-token 1234567890\\n상세)"}
                """, Duration.ZERO);

        // when
        var result = adapter.placeOrder(7L, new Command("SELL", "005930", "MARKET", 1, null));

        // then
        assertThat(result).isEqualTo(new Rejected(ErrorCode.ORDER_MARKET_CLOSED));
        assertThat(output.getAll()).contains("return_msg=[2000](RC4058:장종료 [REDACTED] [REDACTED] [REDACTED] [REDACTED] 상세)")
                .doesNotContain("private-appkey", "private-secretkey", "private-token", "1234567890");
    }

    @Test
    @DisplayName("시장가 매도는 회원 토큰으로 한 번 전송하고 접수와 주문번호를 보존한다")
    void placeOrder_returnsAccepted_marketSell() {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        enqueueToken("member-token");
        server.enqueue(200, "{\"return_code\":0,\"ord_no\":\"0000123\"}", Duration.ZERO);
        // when
        var result = adapter.placeOrder(7L, new Command("SELL", "005930", "MARKET", 2, null));
        // then
        assertThat(result).isEqualTo(new Accepted("0000123"));
        assertThat(server.requests()).hasSize(2);
        var sent = server.requests().get(1);
        assertThat(sent.path()).isEqualTo("/api/dostk/ordr");
        assertThat(sent.headers().getFirst("api-id")).isEqualTo("kt10001");
        assertThat(sent.headers().getFirst("Authorization")).isEqualTo("Bearer member-token");
        assertThat(mapper.readTree(sent.body())).isEqualTo(mapper.readTree("""
                {"dmst_stex_tp":"KRX","stk_cd":"005930","ord_qty":"2","ord_uv":"","trde_tp":"3"}
                """));
        verify(credentials).getMemberCredential(7L);
    }

    @Test
    @DisplayName("토큰 무효 응답은 토큰 갱신 후 한 번만 주문을 재호출한다")
    void placeOrder_refreshesOnce_invalidToken() {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        enqueueToken("old");
        server.enqueue(200, "{\"return_code\":8005,\"return_msg\":\"invalid\"}", Duration.ZERO);
        enqueueToken("new");
        server.enqueue(200, "{\"return_code\":8005,\"return_msg\":\"invalid\"}", Duration.ZERO);
        // when
        var result = adapter.placeOrder(7L, new Command("BUY", "005930", "LIMIT", 1, 50000L));
        // then
        assertThat(result).isInstanceOf(Unknown.class);
        assertThat(server.requests()).hasSize(4);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            """
            {"return_code":0,"ord_no":"0000123","return_code":8005,"ord_no":"","return_msg":"invalid"}
            """,
            """
            {"return_code":8005,"ord_no":"","return_code":0,"ord_no":"0000123","return_msg":"accepted"}
            """,
            """
            {"return_code":0,"return_code":8005,"return_msg":"invalid"}
            """,
            """
            {"return_code":8005,"return_code":0,"ord_no":"0000123","return_msg":"accepted"}
            """,
            """
            {"return_code":8005,"ord_no":"0000123","ord_no":"","return_msg":"invalid"}
            """,
            """
            {"return_code":8005,"return_msg":"accepted","return_msg":"invalid"}
            """,
            """
            {"return_code":8005,"return_code":8005,"return_msg":"invalid"}
            """,
            """
            {"return_code":0,"ord_no":"0000123","ord_no":"0000123"}
            """,
            """
            {"return_code":8005,"return_msg":"invalid","return_msg":"invalid"}
            """,
            """
            {"return_code":8005,"return_msg":"invalid","extra":{"value":1,"value":2}}
            """})
    @DisplayName("중복 JSON 키가 있는 주문 응답은 결과 미확인으로 처리하고 토큰 갱신과 재전송을 하지 않는다")
    void placeOrder_returnsUnknownWithoutRetry_duplicateResponseKeys(String body) {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        enqueueToken("token");
        server.enqueue(200, body, Duration.ZERO);
        enqueueToken("refreshed");
        server.enqueue(200, "{\"return_code\":0,\"ord_no\":\"0000456\"}", Duration.ZERO);
        // when
        var result = adapter.placeOrder(7L, new Command("BUY", "005930", "LIMIT", 1, 50000L));
        // then
        assertThat(result).isInstanceOf(Unknown.class);
        assertThat(tokens.get(credential).value()).isEqualTo("token");
        assertThat(server.requests()).extracting(request -> request.path())
                .containsExactly("/oauth2/token", "/api/dostk/ordr");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{invalid",
            """
            {"return_code":8005,"return_msg":"invalid"} {"return_code":0}
            """})
    @DisplayName("HTTP 200의 손상된 JSON과 후행 토큰은 주문을 재전송하지 않는다")
    void placeOrder_returnsUnknownWithoutRetry_malformedSuccessfulHttpResponse(String body) {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        enqueueToken("token");
        server.enqueue(200, body, Duration.ZERO);
        // when
        var result = adapter.placeOrder(7L, new Command("BUY", "005930", "LIMIT", 1, 50000L));
        // then
        assertThat(result).isInstanceOf(Unknown.class);
        assertThat(server.requests()).extracting(request -> request.path())
                .containsExactly("/oauth2/token", "/api/dostk/ordr");
    }

    @Test
    @DisplayName("토큰 발급 실패는 주문 미전송으로 구분한다")
    void placeOrder_returnsNotSent_tokenFailure() {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        server.enqueue(200, "{\"return_code\":8001}", Duration.ZERO);
        // when
        var result = adapter.placeOrder(7L, new Command("BUY", "005930", "LIMIT", 1, 50000L));
        // then
        assertThat(result).isEqualTo(new NotSent(ErrorCode.KIWOOM_CREDENTIAL_INVALID));
        assertThat(server.requests()).hasSize(1);
    }

    @Test
    @DisplayName("8005 이후 토큰 갱신 실패는 첫 주문 전송 이력을 잃지 않는다")
    void placeOrder_returnsUnknown_refreshFailureAfterTransmission() {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        enqueueToken("old");
        server.enqueue(200, "{\"return_code\":8005,\"return_msg\":\"invalid\"}", Duration.ZERO);
        server.enqueue(200, "{\"return_code\":8001}", Duration.ZERO);
        // when
        var result = adapter.placeOrder(7L, new Command("BUY", "005930", "LIMIT", 1, 50000L));
        // then
        assertThat(result).isInstanceOf(Unknown.class);
        assertThat(server.requests()).hasSize(3);
    }
    @ParameterizedTest
    @ValueSource(strings = {"{invalid", "{\"return_code\":0}", "{\"return_code\":1700}",
            "{\"return_code\":20,\"return_msg\":\"[2000](RC4058:장종료)\"}"})
    @DisplayName("비정상 HTTP와 응답 손상은 주문을 다시 전송하지 않는다")
    void placeOrder_returnsUnknown_withoutRetry(String body) {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        enqueueToken("token");
        server.enqueue(503, body, Duration.ZERO);
        // when
        var result = adapter.placeOrder(7L, new Command("BUY", "005930", "LIMIT", 1, 50000L));
        // then
        assertThat(result).isInstanceOf(Unknown.class);
        assertThat(server.requests()).hasSize(2);
    }

    @Test
    @DisplayName("응답 수신 중 회원 연결이 바뀌어도 이미 확인한 접수 응답을 보존한다")
    void placeOrder_preservesAccepted_connectionChangedDuringResponse() {
        // given
        var current = new java.util.concurrent.atomic.AtomicBoolean(true);
        var scoped = new com.trade101.infra.kiwoom.auth.KiwoomCredential("app", "secret",
                new com.trade101.infra.kiwoom.auth.KiwoomCredential.MemberScope(7, 1), current::get);
        when(credentials.getMemberCredential(7L)).thenReturn(scoped);
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":0,\"ord_no\":\"0000123\"}", () -> current.set(false));
        // when
        var result = adapter.placeOrder(7L, new Command("BUY", "005930", "LIMIT", 1, 50000L));
        // then
        assertThat(result).isEqualTo(new Accepted("0000123"));
        assertThat(server.requests()).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"BUY", "AMEND", "CANCEL"})
    @DisplayName("주문 응답 시간 초과는 결과 미확인이며 자동으로 주문을 재전송하지 않는다")
    void placeOrder_returnsUnknown_responseTimeout(String action, CapturedOutput output) {
        // given
        var factory = new org.springframework.http.client.JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofMillis(100));
        var shortHttp = org.springframework.web.client.RestClient.builder().baseUrl(server.baseUrl())
                .requestFactory(factory).build();
        var shortClient = new com.trade101.infra.kiwoom.client.KiwoomRestClient(shortHttp, limiter, mapper, tokens);
        var timeoutAdapter = new KiwoomOrderAdapter(credentials, new KiwoomOrderApi(shortClient));
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":0,\"ord_no\":\"0000123\"}", Duration.ofSeconds(2));
        // when
        var command = action.equals("BUY") ? new Command("BUY", "005930", "LIMIT", 1, 50000L)
                : change(action, 1, "0000140");
        var result = timeoutAdapter.placeOrder(7L, command);
        // then
        assertThat(result).isInstanceOf(Unknown.class);
        assertThat(server.requests()).hasSize(2);
        assertThat(output.getAll()).containsPattern("(?m)ERROR .*키움 주문 응답.*시간 초과")
                .contains("키움 주문 연동 오류", "definitelyNotSent=false");
    }

    @Test
    @DisplayName("회원 자격증명 조회의 DB 오류는 주문 미전송으로 보존한다")
    void placeOrder_returnsNotSent_credentialStorageFailure() {
        // given
        when(credentials.getMemberCredential(7L)).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("storage"));
        // when
        var result = adapter.placeOrder(7L, new Command("BUY", "005930", "LIMIT", 1, 50000L));
        // then
        assertThat(result).isEqualTo(new NotSent(ErrorCode.INTERNAL_ERROR));
        assertThat(server.requests()).isEmpty();
    }


    @ParameterizedTest
    @CsvSource({"AMEND,kt10002", "CANCEL,kt10003"})
    @DisplayName("정정 접수 번호를 다음 요청에 그대로 쓰고 응답의 최초 번호와 분리한다")
    void placeOrder_preservesTargetAndAcceptedNumber_followupChange(String action, String tr) {
        // given
                var memberCredential = new KiwoomCredential("member-app", "member-secret", new MemberScope(7, 1), () -> true);
        when(credentials.getMemberCredential(7L)).thenReturn(memberCredential);
        enqueueToken("member-token");
        server.enqueue(200, """
                {"return_code":0,"ord_no":"0000140","base_orig_ord_no":"0000139"}
                """, Duration.ZERO);
        server.enqueue(200, """
                {"return_code":0,"ord_no":"0000141","base_orig_ord_no":"0000139"}
                """, Duration.ZERO);
        // when
        var first = (Accepted) adapter.placeOrder(7L, new Command("AMEND", "005930", null, 0, 70000L, "0000139"));
        var second = adapter.placeOrder(7L, change(action, 2, first.orderNumber()));
        // then
        assertThat(first.orderNumber()).isEqualTo("0000140");
        assertThat(second).isEqualTo(new Accepted("0000141"));
        assertThat(server.requests()).hasSize(3);
        var initial = server.requests().get(1);
        var followup = server.requests().get(2);
        assertThat(initial.path()).isEqualTo("/api/dostk/ordr");
        assertThat(followup.path()).isEqualTo(initial.path());
        assertThat(initial.headers().getFirst("api-id")).isEqualTo("kt10002");
        assertThat(followup.headers().getFirst("api-id")).isEqualTo(tr);
        assertThat(initial.headers().getFirst("Authorization")).isEqualTo("Bearer member-token");
        assertThat(followup.headers().getFirst("Authorization")).isEqualTo("Bearer member-token");
        assertThat(mapper.readTree(initial.body())).isEqualTo(mapper.readTree("""
                {"dmst_stex_tp":"KRX","orig_ord_no":"0000139","stk_cd":"005930","mdfy_qty":"0","mdfy_uv":"70000"}
                """));
        String expectedBody = action.equals("AMEND") ? """
                {"dmst_stex_tp":"KRX","orig_ord_no":"0000140","stk_cd":"005930","mdfy_qty":"2","mdfy_uv":"71000"}
                """ : """
                {"dmst_stex_tp":"KRX","orig_ord_no":"0000140","stk_cd":"005930","cncl_qty":"2"}
                """;
        assertThat(mapper.readTree(followup.body())).isEqualTo(mapper.readTree(expectedBody));
        verify(credentials, times(2)).getMemberCredential(7L);
    }

    @ParameterizedTest
    @CsvSource({"AMEND,kt10002", "CANCEL,kt10003"})
    @DisplayName("유효한 토큰 오류만 갱신하고 전량 요청은 0으로 한 번 재전송한다")
    void placeOrder_retriesOnce_invalidChangeToken(String action, String tr) {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        enqueueToken("member-token");
        server.enqueue(200, """
                {"return_code":8005,"return_msg":"토큰 오류"}
                """, Duration.ZERO);
        enqueueToken("renewed-token");
        server.enqueue(200, """
                {"return_code":0,"ord_no":"0000141"}
                """, Duration.ZERO);
        // when
        var result = adapter.placeOrder(7L, change(action, 0, "0000140"));
        // then
        assertThat(result).isEqualTo(new Accepted("0000141"));
        assertThat(server.requests()).hasSize(4);
        var first = server.requests().get(1);
        var retry = server.requests().get(3);
        assertThat(first.headers().getFirst("api-id")).isEqualTo(tr);
        assertThat(retry.headers().getFirst("api-id")).isEqualTo(tr);
        assertThat(first.headers().getFirst("Authorization")).isEqualTo("Bearer member-token");
        assertThat(retry.headers().getFirst("Authorization")).isEqualTo("Bearer renewed-token");
        assertThat(first.body()).isEqualTo(retry.body());
        String quantityField = action.equals("AMEND") ? "mdfy_qty" : "cncl_qty";
        assertThat(mapper.readTree(retry.body()).get(quantityField).stringValue()).isEqualTo("0");
    }

    @ParameterizedTest
    @CsvSource({"AMEND", "CANCEL", "BUY"})
    @DisplayName("미존재 주문번호의 관찰된 거절은 정정·취소에만 적용한다")
    void placeOrder_classifiesObservedRejection_changeActions(String action) {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        enqueueToken("member-token");
        server.enqueue(200, """
                {"return_code":20,"return_msg":"[2000](RC4032:모의투자 원주문번호가 존재하지 않습니다.)","ord_no":null}
                """, Duration.ZERO);
        var command = action.equals("BUY") ? new Command("BUY", "005930", "LIMIT", 1, 50000L)
                : change(action, 0, "9999999");
        // when
        var result = adapter.placeOrder(7L, command);
        // then
        assertThat(result).isEqualTo(action.equals("BUY") ? new Unknown() : new Rejected(ErrorCode.ORDER_REJECTED));
        assertThat(server.requests()).hasSize(2);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "AMEND|[2000](RC4033:모의투자 정정/취소할 수량이 없습니다.)|ORDER_NOTHING_TO_CHANGE",
            "CANCEL|[2000](RC4033:모의투자 정정/취소할 수량이 없습니다.)|ORDER_NOTHING_TO_CHANGE",
            "AMEND|[2000](RC4042:모의투자 정정수량이 정정가능수량을 초과합니다.)|ORDER_CHANGE_QUANTITY_EXCEEDED",
            "CANCEL|[2000](RC4043:모의투자 취소수량이 취소가능수량을 초과합니다.)|ORDER_CHANGE_QUANTITY_EXCEEDED",
            "AMEND|[2000](RC4032:모의투자 원주문번호가 존재하지 않습니다.)|ORDER_REJECTED",
            "CANCEL|[2000](RC4032:모의투자 원주문번호가 존재하지 않습니다.)|ORDER_REJECTED"})
    @DisplayName("장중 관찰한 정정·취소 거절을 API별 사유 오류로 판정한다")
    void placeOrder_returnsReasonRejection_observedChangeRejection(String action, String message, ErrorCode expected) {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        enqueueToken("member-token");
        server.enqueue(200, "{\"return_code\":20,\"return_msg\":\"" + message + "\",\"ord_no\":null}", Duration.ZERO);
        // when
        var result = adapter.placeOrder(7L, change(action, 2, "0000140"));
        // then
        assertThat(result).isEqualTo(new Rejected(expected));
        assertThat(server.requests()).hasSize(2);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "AMEND|[2000](RC4043:모의투자 취소수량이 취소가능수량을 초과합니다.)",
            "CANCEL|[2000](RC4042:모의투자 정정수량이 정정가능수량을 초과합니다.)",
            "AMEND|[2000](RC4044:미관찰 코드)",
            "CANCEL|[2000](RC4034:미관찰 코드)"})
    @DisplayName("API와 엇갈리거나 관찰하지 않은 정정·취소 코드는 결과 미확인으로 둔다")
    void placeOrder_returnsUnknown_mismatchedChangeRejection(String action, String message) {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        enqueueToken("member-token");
        server.enqueue(200, "{\"return_code\":20,\"return_msg\":\"" + message + "\"}", Duration.ZERO);
        // when
        var result = adapter.placeOrder(7L, change(action, 2, "0000140"));
        // then
        assertThat(result).isEqualTo(new Unknown());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "BUY|[2000](RC4033:모의투자 정정/취소할 수량이 없습니다.)",
            "SELL|[2000](RC4033:모의투자 정정/취소할 수량이 없습니다.)",
            "BUY|[2000](RC4042:모의투자 정정수량이 정정가능수량을 초과합니다.)",
            "SELL|[2000](RC4043:모의투자 취소수량이 취소가능수량을 초과합니다.)"})
    @DisplayName("매수·매도의 정정·취소 거절 코드는 결과 미확인으로 둔다")
    void placeOrder_returnsUnknown_changeRejectionForPlacement(String action, String message) {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        enqueueToken("member-token");
        server.enqueue(200, "{\"return_code\":20,\"return_msg\":\"" + message + "\"}", Duration.ZERO);
        // when
        var result = adapter.placeOrder(7L, new Command(action, "005930", "LIMIT", 1, 50000L));
        // then
        assertThat(result).isEqualTo(new Unknown());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"return_code\":20,\"return_msg\":\"[2000](RC4033:수량 없음)\",\"ord_no\":\"0000141\"}",
            "{\"return_code\":20,\"return_msg\":\"[2000](RC4033:수량 없음) [3000](RC4033:수량 없음)\"}",
            "{\"return_code\":20,\"return_msg\":\"[2000](RC4033:수량 없음)(RC4042:초과)\"}",
            "{\"return_code\":2,\"return_msg\":\"[2000](RC4033:수량 없음)\"}",
            "{\"return_code\":\"20\",\"return_msg\":\"[2000](RC4033:수량 없음)\"}"})
    @DisplayName("사유별 정정·취소 거절도 공통 판정 전제가 깨지면 결과 미확인으로 둔다")
    void placeOrder_returnsUnknown_reasonRejectionWithoutPreconditions(String body) {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        enqueueToken("member-token");
        server.enqueue(200, body, Duration.ZERO);
        server.enqueue(200, body, Duration.ZERO);
        // when
        var amended = adapter.placeOrder(7L, change("AMEND", 1, "0000140"));
        var canceled = adapter.placeOrder(7L, change("CANCEL", 1, "0000140"));
        // then
        assertThat(amended).isEqualTo(new Unknown());
        assertThat(canceled).isEqualTo(new Unknown());
    }

    @ParameterizedTest
    @CsvSource({"AMEND", "CANCEL"})
    @DisplayName("HTTP 200이 아닌 사유별 거절 응답은 결과 미확인으로 둔다")
    void placeOrder_returnsUnknown_reasonRejectionNonOkStatus(String action) {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        enqueueToken("member-token");
        server.enqueue(500, "{\"return_code\":20,\"return_msg\":\"[2000](RC4033:수량 없음)\"}", Duration.ZERO);
        // when
        var result = adapter.placeOrder(7L, change(action, 1, "0000140"));
        // then
        assertThat(result).isEqualTo(new Unknown());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}",
            "{\"return_code\":0,\"ord_no\":\"12345678\"}",
            "{\"return_code\":0,\"ord_no\":123}",
            "{\"return_code\":0.0,\"ord_no\":\"001\"}",
            "{\"return_code\":0,\"ord_no\":\"001\",\"ord_no\":\"002\"}",
            "{\"return_code\":0,\"ord_no\":\"001\"} {}",
            "{\"return_code\":20,\"return_msg\":\"[2000](RC4032:오류)\",\"ord_no\":\"001\"}",
            "{\"return_code\":20,\"return_msg\":\"[2000](RC4032:오류) [3000](RC4032:오류)\"}",
            "{\"return_code\":20,\"return_msg\":\"[2000](RC4032:오류)(RC4032:오류)\"}",
            "{\"return_code\":20,\"return_msg\":\"[2000](RC4058:장종료)\"}",
            "{\"return_code\":20,\"return_msg\":\"[2000](RC4010:영업일 아님)\"}",
            "{\"return_code\":2,\"return_msg\":\"[1511:필수 입력 누락]\"}",
            "{\"return_code\":8005,\"return_msg\":\"토큰 오류\",\"ord_no\":\"001\"}"})
    @DisplayName("정정·취소는 근거가 부족하거나 모순된 응답을 재전송하지 않는다")
    void placeOrder_returnsUnknown_ambiguousChangeResponse(String body) {
        // given
        when(credentials.getMemberCredential(7L)).thenReturn(credential);
        enqueueToken("member-token");
        server.enqueue(200, body, Duration.ZERO);
        server.enqueue(200, body, Duration.ZERO);
        // when
        var amended = adapter.placeOrder(7L, change("AMEND", 1, "0000140"));
        var canceled = adapter.placeOrder(7L, change("CANCEL", 1, "0000140"));
        // then
        assertThat(amended).isEqualTo(new Unknown());
        assertThat(canceled).isEqualTo(new Unknown());
        assertThat(server.requests()).hasSize(3);
    }

    private Command change(String action, long quantity, String target) {
        return new Command(action, "005930", null, quantity, action.equals("AMEND") ? 71000L : null, target);
    }
}
