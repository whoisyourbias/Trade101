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
}
