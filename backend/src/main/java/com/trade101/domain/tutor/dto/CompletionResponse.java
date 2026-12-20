package com.trade101.domain.tutor.dto;

import java.time.Instant;

public record CompletionResponse(Long completionId, int firstTryCorrectCount, int exhaustedCount,
        Instant completedAt, QuizResponse quiz) {
}
