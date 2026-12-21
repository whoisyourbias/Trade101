package com.trade101.domain.tutor.dto;

import io.swagger.v3.oas.annotations.media.Schema;

import com.trade101.domain.tutor.sandbox.Answer;
import com.fasterxml.jackson.annotation.JsonInclude;

import com.trade101.domain.tutor.sandbox.StepResult;

public record CheckpointResponse(String stepId, int attempt, StepResult result, String feedback,
        boolean canRetry, AppliedActionResponse appliedSolution, PortfolioResponse portfolio,
        @Schema(description = "ANSWER의 두 번째 오답(EXHAUSTED)에만 공개하는 해당 문항의 정답")
        @JsonInclude(JsonInclude.Include.NON_NULL) Answer revealedAnswer) {
}
