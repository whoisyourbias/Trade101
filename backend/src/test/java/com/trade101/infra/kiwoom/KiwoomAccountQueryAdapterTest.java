package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.trade101.infra.kiwoom.adapter.KiwoomAccountQueryAdapter;
import com.trade101.infra.kiwoom.api.account.KiwoomAccountApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.io.IOException;
import java.time.Duration;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class KiwoomAccountQueryAdapterTest extends KiwoomBusinessTestSupport {
    final KiwoomCredentialProvider credentials = mock(KiwoomCredentialProvider.class);
    final KiwoomAccountQueryAdapter gateway = new KiwoomAccountQueryAdapter(credentials, new KiwoomAccountApi(client));

    KiwoomAccountQueryAdapterTest() throws IOException {
        when(credentials.getMemberCredential(1L)).thenReturn(credential);
    }

    @Test
    @DisplayName("회원 토큰으로 일반조회하고 예수금과 주문가능금액을 구분한다")
    void getDeposit_preservesValues_memberCredential() {
        // given
        enqueueToken("member-token");
        server.enqueue(200, "{\"return_code\":0,\"entr\":\"-000123\",\"ord_alow_amt\":\"000100\",\"d1_entra\":\"\"}", Duration.ZERO);
        // when
        var result = gateway.getDeposit(1L);
        // then
        assertThat(result.depositAmount()).isEqualByComparingTo("-123");
        assertThat(result.availableOrderAmount()).isEqualByComparingTo("100");
        assertThat(result.estimatedDepositD1()).isNull();
        assertThat(result.estimatedDepositD2()).isNull();
        var request = server.requests().get(1);
        assertThat(request.path()).isEqualTo("/api/dostk/acnt");
        assertThat(request.headers().getFirst("api-id")).isEqualTo("kt00001");
        assertThat(request.headers().getFirst("Authorization")).isEqualTo("Bearer member-token");
        assertThat(mapper.readTree(request.body())).isEqualTo(mapper.readTree("{\"qry_tp\":\"2\"}"));
        verify(credentials, never()).getServiceCredential();
    }

    @ParameterizedTest
    @ValueSource(strings = {"123", "true", "{}", "\"abc\"", "\"1e3\""})
    @DisplayName("잘못된 예수금 자료형과 숫자 표현을 정상 누락으로 처리하지 않는다")
    void getDeposit_rejectsInvalidValue_malformedAmount(String raw) {
        // given
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":0,\"entr\":" + raw + "}", Duration.ZERO);
        // when
        var failure = catchThrowableOfType(BusinessException.class, () -> gateway.getDeposit(1L));
        // then
        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_UPSTREAM_ERROR);
    }

    @Test
    @DisplayName("미연결 회원은 외부 호출 없이 연결 필요 오류를 받는다")
    void getDeposit_sendsNothing_missingConnection() {
        // given
        when(credentials.getMemberCredential(2L)).thenThrow(new KiwoomCredentialNotFoundException());
        // when
        var failure = catchThrowableOfType(BusinessException.class, () -> gateway.getDeposit(2L));
        // then
        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_CONNECTION_REQUIRED);
        assertThat(server.requests()).isEmpty();
    }

    @Test
    @DisplayName("잔고 다음 키를 그대로 전달하고 후속 페이지의 누락 요약을 채우지 않는다")
    void getBalance_preservesPagination_twoPages() {
        // given
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":0,\"tot_evlt_pl\":\"-0010\",\"acnt_evlt_remn_indv_tot\":[{\"stk_cd\":\"A005930\",\"cur_prc\":\"-0070000\",\"rmnd_qty\":\"0002\",\"prft_rt\":\"-1.25\"}]}", java.util.Map.of("cont-yn", "Y", "next-key", "a+b/=="));
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        // when
        var first = gateway.getBalance(1L, java.util.Optional.empty());
        var last = gateway.getBalance(1L, java.util.Optional.of(first.nextCursor()));
        // then
        assertThat(first.nextCursor()).isEqualTo("a+b/==");
        assertThat(first.holdings().get(0).stockCode()).isEqualTo("005930");
        assertThat(first.holdings().get(0).currentPrice()).isEqualByComparingTo("70000");
        assertThat(first.holdings().get(0).holdingQuantity()).isEqualTo(2);
        assertThat(first.holdings().get(0).profitRatePercent()).isEqualByComparingTo("-1.25");
        assertThat(first.summary().totalEvaluationProfitLoss()).isEqualByComparingTo("-10");
        assertThat(last.summary().totalEvaluationProfitLoss()).isNull();
        assertThat(last.holdings()).isEmpty();
        assertThat(last.nextCursor()).isNull();
        assertThat(server.requests()).hasSize(3);
        assertThat(server.requests().get(1).headers().getFirst("next-key")).isNull();
        var next = server.requests().get(2);
        assertThat(next.headers().getFirst("next-key")).isEqualTo("a+b/==");
        assertThat(next.headers().getFirst("cont-yn")).isEqualTo("Y");
        assertThat(next.headers().getFirst("api-id")).isEqualTo("kt00018");
        assertThat(mapper.readTree(next.body())).isEqualTo(mapper.readTree("{\"qry_tp\":\"1\",\"dmst_stex_tp\":\"KRX\"}"));
        assertThat(time.instant()).isEqualTo(java.time.Instant.EPOCH.plusSeconds(1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "[null]", "[1]", "[{\"rmnd_qty\":\"1.2\"}]", "[{\"stk_cd\":\"X123456\"}]", "[{\"rmnd_qty\":\"99999999999999999999\"}]",
            "[{\"stk_cd\":\"005930\"}]", "[{\"stk_cd\":\"B005930\"}]", "[{\"stk_cd\":\"A00593\"}]", "[{\"stk_cd\":\"A0059300\"}]",
            "[{\"stk_cd\":\"A0015g0\"}]", "[{\"stk_cd\":\"A0015-0\"}]", "[{\"stk_cd\":\" A005930\"}]"})
    @DisplayName("잘못된 잔고 목록과 수량 및 종목코드를 거절한다")
    void getBalance_rejectsMalformedHoldings_invalidRows(String rows) {
        // given
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":0,\"acnt_evlt_remn_indv_tot\":" + rows + "}", Duration.ZERO);
        // when
        var failure = catchThrowableOfType(BusinessException.class,
                () -> gateway.getBalance(1L, java.util.Optional.empty()));
        // then
        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_UPSTREAM_ERROR);
    }

    @ParameterizedTest
    @CsvSource({"A0015G0,0015G0", "A03473K,03473K", "A02826K,02826K", "A0220WL,0220WL", "A0000J0,0000J0",
            "A0030R0,0030R0", "A0070X0,0070X0", "J57MCRA,57MCRA", "Q500001,500001"})
    @DisplayName("영문 대문자가 섞인 잔고 종목번호의 접두어를 떼고 종목코드로 반환한다")
    void getBalance_stripsPrefix_alphanumericStockCode(String raw, String expected) {
        // given
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":0,\"acnt_evlt_remn_indv_tot\":[{\"stk_cd\":\"" + raw + "\"}]}", Duration.ZERO);
        // when
        var balance = gateway.getBalance(1L, java.util.Optional.empty());
        // then
        assertThat(balance.holdings()).singleElement()
                .extracting(holding -> holding.stockCode()).isEqualTo(expected);
    }

    @Test
    @DisplayName("숫자 종목과 영문 포함 종목이 섞인 잔고를 모두 반환한다")
    void getBalance_keepsAllHoldings_mixedStockCodes() {
        // given
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":0,\"acnt_evlt_remn_indv_tot\":[{\"stk_cd\":\"A005930\"},{\"stk_cd\":\"A03473K\"}]}",
                Duration.ZERO);
        // when
        var balance = gateway.getBalance(1L, java.util.Optional.empty());
        // then
        assertThat(balance.holdings()).extracting(holding -> holding.stockCode()).containsExactly("005930", "03473K");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"rmnd_qty\":\"0001\"}", "{\"stk_cd\":null}", "{\"stk_cd\":\"  \"}"})
    @DisplayName("잔고 종목번호가 없거나 공백뿐이면 종목코드를 비워 반환한다")
    void getBalance_returnsNullStockCode_missingStockNumber(String row) {
        // given
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":0,\"acnt_evlt_remn_indv_tot\":[" + row + "]}", Duration.ZERO);
        // when
        var balance = gateway.getBalance(1L, java.util.Optional.empty());
        // then
        assertThat(balance.holdings()).singleElement()
                .extracting(holding -> holding.stockCode()).isNull();
    }

    @Test
    @DisplayName("후속 페이지 표시가 있어도 다음 키가 없으면 실패한다")
    void getBalance_rejectsMissingKey_continuationExpected() {
        // given
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":0}", java.util.Map.of("cont-yn", "Y"));
        // when
        var failure = catchThrowableOfType(BusinessException.class,
                () -> gateway.getBalance(1L, java.util.Optional.empty()));
        // then
        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_UPSTREAM_ERROR);
        assertThat(server.requests()).hasSize(2);
    }

    @Test
    @DisplayName("서로 다른 회원은 각자의 토큰으로 계좌를 조회한다")
    void getDeposit_isolatesCredentials_twoMembers() {
        // given
        var second = new com.trade101.infra.kiwoom.auth.KiwoomCredential("second-app", "second-secret");
        when(credentials.getMemberCredential(2L)).thenReturn(second);
        enqueueToken("first-token");
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        enqueueToken("second-token");
        server.enqueue(200, "{\"return_code\":0}", Duration.ZERO);
        // when
        gateway.getDeposit(1L);
        gateway.getDeposit(2L);
        // then
        assertThat(server.requests().get(1).headers().getFirst("Authorization")).isEqualTo("Bearer first-token");
        assertThat(server.requests().get(3).headers().getFirst("Authorization")).isEqualTo("Bearer second-token");
        verify(credentials, never()).getServiceCredential();
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"8001,KIWOOM_CREDENTIAL_INVALID", "8050,KIWOOM_IP_UNREGISTERED", "1700,KIWOOM_RATE_LIMIT", "9999,KIWOOM_UPSTREAM_ERROR"})
    @DisplayName("계좌 조회의 키움 거절을 기존 서비스 오류로 전달한다")
    void getDeposit_mapsFailure_upstreamRejects(int code, ErrorCode expected) {
        // given
        enqueueToken("token");
        server.enqueue(200, "{\"return_code\":" + code + "}", Duration.ZERO);
        // when
        var failure = catchThrowableOfType(BusinessException.class, () -> gateway.getDeposit(1L));
        // then
        assertThat(failure.getErrorCode()).isEqualTo(expected);
        assertThat(server.requests()).hasSize(2);
    }
}
