package com.trade101.domain.tutor.evaluation.model;

import java.time.Instant;
import java.util.Objects;

public record QuizRecord(ItemKey itemKey, boolean correct, Instant submittedAt, long sequence) {
    public QuizRecord {
        Objects.requireNonNull(itemKey, "itemKey");
        Objects.requireNonNull(submittedAt, "submittedAt");
    }
}
