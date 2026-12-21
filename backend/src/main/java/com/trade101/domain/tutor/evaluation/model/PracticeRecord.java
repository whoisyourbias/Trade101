package com.trade101.domain.tutor.evaluation.model;

import java.time.Instant;
import java.util.Objects;

public record PracticeRecord(ItemKey itemKey, boolean firstTryCorrect, PracticeFinalResult finalResult,
                             Instant judgedAt, long sequence) {
    public PracticeRecord {
        Objects.requireNonNull(itemKey, "itemKey");
        Objects.requireNonNull(finalResult, "finalResult");
        Objects.requireNonNull(judgedAt, "judgedAt");
        if (firstTryCorrect && finalResult == PracticeFinalResult.EXHAUSTED) {
            throw new IllegalArgumentException("첫 시도 정답의 최종 결과는 CORRECT여야 합니다: " + itemKey);
        }
    }
}
