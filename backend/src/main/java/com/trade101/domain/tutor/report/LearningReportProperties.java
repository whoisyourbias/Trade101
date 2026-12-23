package com.trade101.domain.tutor.report;

import lombok.Getter;
import lombok.Setter;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Getter
@Setter
@Component
@ConfigurationProperties("trade101.tutor.report")
public class LearningReportProperties implements InitializingBean {
    private int maxInputLength = 60000;
    private boolean includeExplanation;

    @Override
    public void afterPropertiesSet() {
        if (maxInputLength <= 0) {
            throw new IllegalStateException("Learning report max-input-length must be positive");
        }
    }
}
