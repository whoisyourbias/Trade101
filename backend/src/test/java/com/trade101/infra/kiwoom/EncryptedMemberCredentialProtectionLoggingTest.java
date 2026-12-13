package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.infra.kiwoom.auth.EncryptedMemberCredentialProtection;
import com.trade101.infra.kiwoom.config.KiwoomProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class EncryptedMemberCredentialProtectionLoggingTest {
    @ParameterizedTest
    @ValueSource(strings = {"", "private-invalid-key", "YQ=="})
    @DisplayName("지문 키 설정 오류는 비밀값 없이 잘못된 설정 이름을 기록한다")
    void fingerprint_logsSettingWithoutValue_whenKeyIsInvalid(String key, CapturedOutput output) {
        // given
        var protection = new EncryptedMemberCredentialProtection(new KiwoomProperties(), "v1", "", key, "");

        // when
        assertThatThrownBy(() -> protection.fingerprint("private-app"))
                .isInstanceOf(IllegalStateException.class);

        // then
        assertThat(output.getAll()).contains("setting=TRADE101_MEMBER_FINGERPRINT_KEY", "EXPECTED_BASE64_32_BYTES")
                .doesNotContain("private-app", "private-invalid-key", "YQ==");
    }
}
