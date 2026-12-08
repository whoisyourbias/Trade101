package com.trade101.infra.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.trade101.domain.member.gateway.AuthMailGateway;
import java.net.URI;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mail.javamail.JavaMailSender;

class AuthMailConfigurationTest {
    private final ApplicationContextRunner contexts = new ApplicationContextRunner()
            .withUserConfiguration(AuthMailConfiguration.class);

    @ParameterizedTest
    @ValueSource(strings = {
            "trade101.member.mail.transport=",
            "trade101.member.mail.transport=smtp",
            "trade101.member.mail.from=",
            "trade101.member.mail.from=bad address",
            "trade101.member.mail.region=wrong",
            "trade101.member.public-url=",
            "trade101.member.public-url=http://trade101.example.test",
            "trade101.member.public-url=https://trade101.example.test?token=test"
    })
    @DisplayName("운영 메일 필수 설정이 없거나 잘못되면 애플리케이션이 시작하지 않는다")
    void configure_rejectsInvalidSettings_whenEnvironmentUsesSes(String invalid) {
        // given
        var production = contexts.withPropertyValues("spring.profiles.active=prod",
                "trade101.member.mail.transport=ses", "trade101.member.mail.from=no-reply@example.test",
                "trade101.member.mail.region=ap-northeast-2", "trade101.member.public-url=https://trade101.example.test",
                invalid);

        // when
        production.run(context -> {
            // then
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalStateException.class);
        });
    }

    @Test
    @DisplayName("로컬에서는 Mailpit을 사용하고 테스트에서는 명시된 메일 대역을 유지한다")
    void configure_preservesMailpitAndTestGateway_whenProfilesAreExplicit() {
        // given
        var local = contexts.withPropertyValues("spring.profiles.active=local",
                "trade101.member.mail.transport=smtp", "trade101.member.mail.from=trade101@localhost",
                "trade101.member.public-url=http://localhost:5173")
                .withBean(JavaMailSender.class, () -> mock(JavaMailSender.class));
        AuthMailGateway fake = mock(AuthMailGateway.class);
        var test = contexts.withPropertyValues("spring.profiles.active=test")
                .withBean(AuthMailGateway.class, () -> fake);

        // when
        local.run(context -> {
            // then
            assertThat(context).hasNotFailed().hasSingleBean(AuthMailGateway.class);
            assertThat(context.getBean("authLinkOrigin", URI.class)).isEqualTo(URI.create("http://localhost:5173"));
        });
        test.run(context -> {
            // then
            assertThat(context).hasNotFailed().hasSingleBean(AuthMailGateway.class);
            assertThat(context.getBean(AuthMailGateway.class)).isSameAs(fake);
        });
    }
}
