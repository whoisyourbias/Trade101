package com.trade101.domain.tutor.report;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class LearningReportPropertiesTest {
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withUserConfiguration(ReportConfiguration.class);

    @Test
    @DisplayName("리포트 입력 상한은 기본 60000자이고 설정으로 바꿀 수 있다")
    void bind_usesDefaultAndOverride_positiveLimit() {
        // given
        var configured = contextRunner.withPropertyValues("trade101.tutor.report.max-input-length=50000");

        // when
        contextRunner.run(context -> {
            // then
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(LearningReportProperties.class).getMaxInputLength()).isEqualTo(60000);
        });
        configured.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(LearningReportProperties.class).getMaxInputLength()).isEqualTo(50000);
        });
    }

    @Test
    @DisplayName("해설 포함 설정은 기본 false이며 외부 설정으로 활성화한다")
    void bind_enablesExplanation_onlyWhenConfigured() {
        // given
        var configured = contextRunner.withPropertyValues("trade101.tutor.report.include-explanation=true");

        // when
        contextRunner.run(context -> {
            // then
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(LearningReportProperties.class).isIncludeExplanation()).isFalse();
        });
        configured.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(LearningReportProperties.class).isIncludeExplanation()).isTrue();
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    @DisplayName("리포트 입력 상한이 0 이하이면 컨텍스트 기동에 실패한다")
    void bind_failsStartup_nonPositiveLimit(int limit) {
        // given
        var configured = contextRunner.withPropertyValues("trade101.tutor.report.max-input-length=" + limit);

        // when
        configured.run(context -> {
            // then
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalStateException.class);
        });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(LearningReportProperties.class)
    static class ReportConfiguration {}
}
