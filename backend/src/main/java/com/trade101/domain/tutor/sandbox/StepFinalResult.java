package com.trade101.domain.tutor.sandbox;

import com.trade101.domain.tutor.content.model.StepType;

public record StepFinalResult(String stepId, StepType stepType, String conceptId, boolean guided,
        boolean firstTryCorrect, FinalResult finalResult) {
    public enum FinalResult {
        CORRECT, EXHAUSTED
    }
}
