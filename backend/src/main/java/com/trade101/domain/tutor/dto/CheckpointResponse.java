package com.trade101.domain.tutor.dto;

import com.trade101.domain.tutor.sandbox.StepResult;

public record CheckpointResponse(String stepId, int attempt, StepResult result, String feedback,
        boolean canRetry, AppliedActionResponse appliedSolution, PortfolioResponse portfolio) {
}
