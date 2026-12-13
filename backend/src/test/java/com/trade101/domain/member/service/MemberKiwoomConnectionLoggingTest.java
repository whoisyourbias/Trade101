package com.trade101.domain.member.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.trade101.domain.member.entity.Member;
import com.trade101.domain.member.gateway.KiwoomCredentialVerifier;
import com.trade101.domain.member.gateway.MemberKiwoomCredentialPolicy;
import com.trade101.domain.member.gateway.MemberCredentialProtection;
import com.trade101.domain.member.gateway.MemberCredentialProtection.Keys;
import com.trade101.domain.member.gateway.MemberCredentialProtection.ProtectedKeys;
import com.trade101.domain.member.repository.MemberKiwoomConnectionRepository;
import com.trade101.domain.member.repository.MemberRepository;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Clock;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(OutputCaptureExtension.class)
class MemberKiwoomConnectionLoggingTest {
    @ParameterizedTest
    @ValueSource(strings = {"REAUTHENTICATE", "FINGERPRINT", "AVAILABILITY", "VERIFY_CREDENTIAL", "ENCRYPT", "SAVE_CONNECTION"})
    @DisplayName("연결 실패는 단계와 오류를 기록하고 비밀값 없이 원래 예외를 전달한다")
    void connect_logsStageWithoutSecrets_whenConnectionFails(String stage, CapturedOutput output) {
        // given
        var members = mock(MemberRepository.class);
        var connections = mock(MemberKiwoomConnectionRepository.class);
        var verifier = mock(KiwoomCredentialVerifier.class);
        var protection = mock(MemberCredentialProtection.class);
        var policy = mock(MemberKiwoomCredentialPolicy.class);
        var sessions = mock(MemberSessionService.class);
        var limits = mock(MemberRateLimiter.class);
        var passwords = mock(PasswordEncoder.class);
        var tx = mock(TransactionTemplate.class);
        var identity = new Identity(7, 0, "private-session");
        var keys = new Keys("private-app", "private-secret");
        var member = mock(Member.class);
        when(members.findById(7L)).thenReturn(Optional.of(member));
        when(passwords.matches("private-password", member.getPasswordHash())).thenReturn(true);
        when(limits.reauth(7L)).thenReturn(() -> {});
        when(protection.fingerprint(keys.appKey())).thenReturn(new byte[32]);
        when(protection.protect(7, keys)).thenReturn(new ProtectedKeys(new byte[1], new byte[12], "v1"));
        RuntimeException failure = stage.equals("VERIFY_CREDENTIAL")
                ? new BusinessException(ErrorCode.KIWOOM_IP_UNREGISTERED)
                : new IllegalStateException("private-app private-secret private-password private-session");
        switch (stage) {
            case "REAUTHENTICATE" -> doThrow(failure).when(sessions).requireCurrent(identity);
            case "FINGERPRINT" -> when(protection.fingerprint(keys.appKey())).thenThrow(failure);
            case "AVAILABILITY" -> when(policy.conflictsWithService(keys.appKey())).thenThrow(failure);
            case "VERIFY_CREDENTIAL" -> doThrow(failure).when(verifier).verify(keys);
            case "ENCRYPT" -> when(protection.protect(7, keys)).thenThrow(failure);
            case "SAVE_CONNECTION" -> when(tx.execute(any())).thenThrow(failure);
            default -> throw new AssertionError(stage);
        }
        var service = new MemberKiwoomConnectionService(members, connections, verifier, protection, sessions,
                new MemberLifecycle(), limits, passwords, tx, mock(ApplicationEventPublisher.class), Clock.systemUTC(), policy, "");

        // when
        assertThatThrownBy(() -> service.connect(identity, "private-password", keys)).isSameAs(failure);

        // then
        assertThat(output.getAll()).contains("memberId=7", "stage=" + stage, "serverEgressIpConfigured=false")
                .contains("errorCode=" + (stage.equals("VERIFY_CREDENTIAL") ? "KIWOOM_IP_UNREGISTERED" : "INTERNAL_ERROR"))
                .doesNotContain("private-app", "private-secret", "private-password", "private-session", "연결 완료");
    }
}
