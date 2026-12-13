package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.trade101.domain.member.entity.MemberKiwoomConnection;
import com.trade101.domain.member.gateway.MemberKiwoomCredentialPolicy;
import com.trade101.domain.member.gateway.MemberCredentialProtection;
import com.trade101.domain.member.gateway.MemberCredentialProtection.Keys;
import com.trade101.domain.member.repository.MemberKiwoomConnectionRepository;
import com.trade101.domain.member.repository.MemberRepository;
import com.trade101.domain.member.service.MemberLifecycle;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.adapter.KiwoomAccountQueryAdapter;
import com.trade101.infra.kiwoom.api.account.KiwoomAccountApi;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomCredentialProvider;
import com.trade101.infra.kiwoom.auth.MemberKiwoomCredentialProvider;
import com.trade101.infra.kiwoom.client.KiwoomPage;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class KiwoomConnectionLoggingTest {
    private static final String APP_KEY = "sentinel-app-key";
    private static final String SECRET_KEY = "sentinel-secret-key";
    private static final String CURSOR = "sentinel-cursor";

    @ParameterizedTest
    @ValueSource(strings = {"MEMBER_ID_MISSING", "MEMBER_NOT_FOUND", "CONNECTION_NOT_FOUND", "SERVICE_APP_KEY_CONFLICT"})
    @DisplayName("자격증명 조회 거부 사유를 구분하고 키를 로그에 남기지 않는다")
    void getMemberCredential_logsReason_connectionUnavailable(String reason, CapturedOutput output) {
        // given
        var settings = new KiwoomProperties();
        settings.setAppKey(APP_KEY);
        settings.setSecretKey(SECRET_KEY);
        var members = mock(MemberRepository.class);
        var connections = mock(MemberKiwoomConnectionRepository.class);
        var protection = mock(MemberCredentialProtection.class);
        var policy = mock(MemberKiwoomCredentialPolicy.class);
        var provider = new MemberKiwoomCredentialProvider(settings, members, connections, protection, new MemberLifecycle(), policy);
        Long memberId = reason.equals("MEMBER_ID_MISSING") ? null : 42L;
        if (reason.equals("CONNECTION_NOT_FOUND") || reason.equals("SERVICE_APP_KEY_CONFLICT")) {
            when(members.connectionVersion(42L)).thenReturn(Optional.of(3L));
        }
        if (reason.equals("SERVICE_APP_KEY_CONFLICT")) {
            when(connections.findById(42L)).thenReturn(Optional.of(new MemberKiwoomConnection(42L)));
            when(protection.open(eq(42L), any())).thenReturn(new Keys(APP_KEY, SECRET_KEY));
            when(policy.conflictsWithService(APP_KEY)).thenReturn(true);
        }

        // when
        var failure = catchThrowable(() -> provider.getMemberCredential(memberId));

        // then
        assertThat(failure).isInstanceOf(KiwoomCredentialNotFoundException.class);
        assertThat(output.getAll()).contains("reason=" + reason, "memberId=" + memberId)
                .doesNotContain(APP_KEY, SECRET_KEY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CREDENTIAL_LOOKUP", "KIWOOM_REQUEST", "RESPONSE_MAPPING", "CONNECTION_CHECK"})
    @DisplayName("잔고 실패 단계와 오류 코드를 기록하고 자격증명과 커서를 숨긴다")
    void getBalance_logsStage_queryFails(String stage, CapturedOutput output) {
        // given
        var credentials = mock(KiwoomCredentialProvider.class);
        var api = mock(KiwoomAccountApi.class);
        var gateway = new KiwoomAccountQueryAdapter(credentials, api);
        var credential = new KiwoomCredential(APP_KEY, SECRET_KEY, new KiwoomCredential.MemberScope(42L, 3L), () -> false);
        when(credentials.getMemberCredential(42L)).thenReturn(credential);
        var page = new KiwoomPage(JsonMapper.builder().build().readTree(
                stage.equals("RESPONSE_MAPPING") ? "{\"acnt_evlt_remn_indv_tot\":123}" : "{}"), Optional.empty());
        when(api.getBalance(credential, Optional.of(CURSOR))).thenReturn(page);
        if (stage.equals("CREDENTIAL_LOOKUP")) {
            when(credentials.getMemberCredential(42L)).thenThrow(new KiwoomCredentialNotFoundException());
        }
        if (stage.equals("KIWOOM_REQUEST")) {
            when(api.getBalance(credential, Optional.of(CURSOR))).thenThrow(KiwoomException.upstream());
        }

        // when
        var failure = catchThrowableOfType(BusinessException.class, () -> gateway.getBalance(42L, Optional.of(CURSOR)));

        // then
        assertThat(output.getAll()).contains("memberId=42", "apiId=kt00018", "continuation=true",
                "stage=" + stage, "errorCode=" + failure.getErrorCode(), "elapsedMs=")
                .doesNotContain(APP_KEY, SECRET_KEY, CURSOR);
        if (stage.equals("CONNECTION_CHECK")) {
            assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_CONNECTION_REQUIRED);
            assertThat(output.getAll()).contains("reason=CONNECTION_CHANGED", "connectionVersion=3");
        }
        if (stage.equals("CREDENTIAL_LOOKUP")) {
            verifyNoInteractions(api);
        }
    }

    @Test
    @DisplayName("예수금 내부 오류는 원본 예외를 유지하면서 로그에서 메시지와 원인을 제외한다")
    void getDeposit_hidesExceptionDetails_credentialLookupFails(CapturedOutput output) {
        // given
        var credentials = mock(KiwoomCredentialProvider.class);
        var api = mock(KiwoomAccountApi.class);
        var gateway = new KiwoomAccountQueryAdapter(credentials, api);
        var original = new IllegalStateException(APP_KEY, new RuntimeException(SECRET_KEY));
        when(credentials.getMemberCredential(42L)).thenThrow(original);

        // when
        var failure = catchThrowable(() -> gateway.getDeposit(42L));

        // then
        assertThat(failure).isSameAs(original);
        assertThat(output.getAll()).contains("apiId=kt00001", "stage=CREDENTIAL_LOOKUP", "exceptionType=IllegalStateException")
                .doesNotContain(APP_KEY, SECRET_KEY);
        verifyNoInteractions(api);
    }
}
