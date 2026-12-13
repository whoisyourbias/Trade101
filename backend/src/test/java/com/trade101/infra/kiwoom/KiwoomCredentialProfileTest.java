package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.trade101.domain.member.entity.MemberKiwoomConnection;
import com.trade101.domain.member.gateway.MemberCredentialProtection;
import com.trade101.domain.member.gateway.MemberCredentialProtection.Keys;
import com.trade101.domain.member.gateway.MemberKiwoomCredentialPolicy;
import com.trade101.domain.member.repository.MemberKiwoomConnectionRepository;
import com.trade101.domain.member.repository.MemberRepository;
import com.trade101.domain.member.service.MemberLifecycle;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.auth.*;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import com.trade101.infra.kiwoom.error.KiwoomCredentialNotFoundException;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class KiwoomCredentialProfileTest {
    private final MemberRepository members = mock(MemberRepository.class);
    private final MemberKiwoomConnectionRepository connections = mock(MemberKiwoomConnectionRepository.class);
    private final ApplicationContextRunner contexts = new ApplicationContextRunner()
            .withUserConfiguration(LocalKiwoomCredentialProvider.class, MemberKiwoomCredentialProvider.class,
                    LocalMemberKiwoomCredentialPolicy.class, DefaultMemberKiwoomCredentialPolicy.class,
                    EncryptedMemberCredentialProtection.class, MemberLifecycle.class)
            .withBean(MemberRepository.class, () -> members)
            .withBean(MemberKiwoomConnectionRepository.class, () -> connections)
            .withBean(KiwoomProperties.class, () -> {
                var settings = new KiwoomProperties();
                settings.setAppKey("service-app");
                settings.setSecretKey("service-secret");
                return settings;
            })
            .withPropertyValues("trade101.member.encryption-key-id=v1",
                    "trade101.member.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                    "trade101.member.fingerprint-key=AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=");

    @ParameterizedTest
    @ValueSource(strings = {"local", "test", "prod", "default"})
    @DisplayName("로컬에서만 로컬 공급자와 허용 정책을 하나씩 등록한다")
    void configure_selectsProviderAndPolicy_activeProfile(String profile) {
        // given
        var configured = contexts.withPropertyValues("spring.profiles.active=" + profile);

        // when
        configured.run(context -> {
            // then
            assertThat(context).hasNotFailed().hasSingleBean(KiwoomCredentialProvider.class)
                    .hasSingleBean(MemberKiwoomCredentialPolicy.class);
            var provider = context.getBean(KiwoomCredentialProvider.class);
            var policy = context.getBean(MemberKiwoomCredentialPolicy.class);
            assertThat(provider).isInstanceOf(profile.equals("local")
                    ? LocalKiwoomCredentialProvider.class : MemberKiwoomCredentialProvider.class);
            assertThat(policy).isInstanceOf(profile.equals("local")
                    ? LocalMemberKiwoomCredentialPolicy.class : DefaultMemberKiwoomCredentialPolicy.class);
            assertThat(policy.conflictsWithService("service-app")).isEqualTo(!profile.equals("local"));
            assertThat(policy.conflictsWithService("another-app")).isFalse();
        });
    }

    @Test
    @DisplayName("로컬은 등록된 회원 키와 무관하게 여러 회원에게 서비스 키와 회원별 범위를 제공한다")
    void getMemberCredential_returnsServiceKeysWithMemberScope_localWithoutRegistration() {
        // given
        when(members.connectionVersion(1L)).thenReturn(Optional.of(2L));
        when(members.connectionVersion(42L)).thenReturn(Optional.of(7L));

        contexts.withPropertyValues("spring.profiles.active=local").run(context -> {
            var provider = context.getBean(KiwoomCredentialProvider.class);

            // when
            var first = provider.getMemberCredential(1L);
            var second = provider.getMemberCredential(42L);

            // then
            assertThat(first.appKey()).isEqualTo(provider.getServiceCredential().appKey());
            assertThat(second.appKey()).isEqualTo(first.appKey());
            assertThat(first.secretKey()).isEqualTo(provider.getServiceCredential().secretKey());
            assertThat(second.secretKey()).isEqualTo(first.secretKey());
            assertThat(first.memberScope()).isEqualTo(new KiwoomCredential.MemberScope(1L, 2L));
            assertThat(second.memberScope()).isEqualTo(new KiwoomCredential.MemberScope(42L, 7L));
            assertThat(first.whileCurrent(() -> "current")).isEqualTo("current");
            verifyNoInteractions(connections);
        });
    }

    @Test
    @DisplayName("로컬에서도 연결 버전 변경과 회원 삭제는 기존 자격증명을 무효화한다")
    void requireCurrent_rejectsOldCredential_localConnectionChanges() {
        // given
        when(members.connectionVersion(42L)).thenReturn(Optional.of(7L));
        contexts.withPropertyValues("spring.profiles.active=local").run(context -> {
            var provider = context.getBean(KiwoomCredentialProvider.class);
            var original = provider.getMemberCredential(42L);

            // when
            when(members.connectionVersion(42L)).thenReturn(Optional.of(8L));
            var changed = catchThrowableOfType(BusinessException.class, original::requireCurrent);
            var current = provider.getMemberCredential(42L);
            when(members.connectionVersion(42L)).thenReturn(Optional.empty());
            var deleted = catchThrowableOfType(BusinessException.class, () -> current.whileCurrent(() -> "unused"));

            // then
            assertThat(changed.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_CONNECTION_REQUIRED);
            assertThat(deleted.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_CONNECTION_REQUIRED);
            assertThatThrownBy(() -> provider.getMemberCredential(null)).isInstanceOf(KiwoomCredentialNotFoundException.class);
            assertThatThrownBy(() -> provider.getMemberCredential(42L)).isInstanceOf(KiwoomCredentialNotFoundException.class);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"test", "prod"})
    @DisplayName("테스트와 운영은 DB 회원 키를 사용하고 서비스 앱키와 같은 등록 키를 거부한다")
    void getMemberCredential_usesStoredKeysAndRejectsServiceKey_nonLocal(String profile) {
        // given
        when(members.connectionVersion(42L)).thenReturn(Optional.of(7L));
        contexts.withPropertyValues("spring.profiles.active=" + profile).run(context -> {
            var provider = context.getBean(KiwoomCredentialProvider.class);
            var protection = context.getBean(MemberCredentialProtection.class);
            var stored = protection.protect(42L, new Keys("member-app", "member-secret"));
            var row = new MemberKiwoomConnection(42L);
            row.replace(protection.fingerprint("member-app"), stored.ciphertext(), stored.nonce(), stored.keyId(), Instant.EPOCH);
            when(connections.findById(42L)).thenReturn(Optional.of(row));

            // when
            var member = provider.getMemberCredential(42L);
            var collision = protection.protect(42L, new Keys("service-app", "service-secret"));
            row.replace(protection.fingerprint("service-app"), collision.ciphertext(), collision.nonce(), collision.keyId(), Instant.EPOCH);
            var failure = catchThrowable(() -> provider.getMemberCredential(42L));

            // then
            assertThat(member.appKey()).isEqualTo("member-app");
            assertThat(member.secretKey()).isEqualTo("member-secret");
            assertThat(member.memberScope()).isEqualTo(new KiwoomCredential.MemberScope(42L, 7L));
            assertThat(failure).isInstanceOf(KiwoomCredentialNotFoundException.class);
        });
    }
}
