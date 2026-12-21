package com.trade101.domain.tutor.content.model;

import java.util.Arrays;
import java.util.Optional;

public enum LearningArea {
    BASIC,
    ORDER,
    SETTLEMENT,
    PORTFOLIO,
    CHART;

    public static Optional<LearningArea> fromCode(String code) {
        return Arrays.stream(values()).filter(area -> area.name().equals(code)).findFirst();
    }
}
