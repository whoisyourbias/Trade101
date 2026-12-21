package com.trade101.domain.tutor.evaluation.model;

public record Ratio(int numerator, int denominator, int percent) {
    public Ratio {
        if (denominator < 1 || numerator < 0 || numerator > denominator) {
            throw new IllegalArgumentException("비율은 0 <= 분자 <= 분모이고 분모는 1 이상이어야 합니다");
        }
        if (percent != roundedPercent(numerator, denominator)) {
            throw new IllegalArgumentException("퍼센트가 분자·분모의 반올림 결과와 다릅니다");
        }
    }

    public static Ratio of(int numerator, int denominator) {
        if (denominator == 0) {
            return null;
        }
        return new Ratio(numerator, denominator, roundedPercent(numerator, denominator));
    }

    private static int roundedPercent(int numerator, int denominator) {
        return (int) ((numerator * 200L + denominator) / (denominator * 2L));
    }
}
