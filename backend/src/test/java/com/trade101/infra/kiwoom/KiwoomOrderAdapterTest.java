package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.trade101.domain.order.gateway.OrderGateway.*;
import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.adapter.KiwoomOrderAdapter;
import com.trade101.infra.kiwoom.api.order.KiwoomOrderApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.client.KiwoomResponse.OrderResponse;
import java.io.IOException;
import java.time.Duration;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class KiwoomOrderAdapterTest extends KiwoomBusinessTestSupport {
    final KiwoomCredentialProvider credentials = mock(KiwoomCredentialProvider.class);
    final KiwoomOrderAdapter adapter = new KiwoomOrderAdapter(credentials, new KiwoomOrderApi(client));

    KiwoomOrderAdapterTest() throws IOException {}

    @ParameterizedTest
    @CsvSource({"2, [1517:입력 오류], INVALID_INPUT", "7, [1902:종목 없음], INVALID_INPUT",
            "20, [2000](RC4058:장종료), ORDER_REJECTED", "20, [2000](RC4027:가격), ORDER_REJECTED",
            "20, [2000](800033:수량), ORDER_REJECTED", "20, [2000](RC4025:증거금), ORDER_REJECTED"})
    @DisplayName("관찰된 여섯 조합만 명시적 거절로 판정한다")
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
}
