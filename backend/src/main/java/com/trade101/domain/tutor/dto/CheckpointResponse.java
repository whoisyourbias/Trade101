package com.trade101.domain.tutor.dto;

import com.trade101.domain.tutor.sandbox.Answer;
import com.fasterxml.jackson.annotation.JsonInclude;

import com.trade101.domain.tutor.sandbox.StepResult;

public record CheckpointResponse(String stepId, int attempt, StepResult result, String feedback,
        boolean canRetry, AppliedActionResponse appliedSolution, PortfolioResponse portfolio,
        @JsonInclude(JsonInclude.Include.NON_NULL) Answer revealedAnswer) {
}
