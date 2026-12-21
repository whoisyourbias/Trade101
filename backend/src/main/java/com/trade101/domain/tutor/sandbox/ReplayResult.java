package com.trade101.domain.tutor.sandbox;

import java.util.List;

public record ReplayResult(
        List<StepOutcome> outcomes,
        SandboxPortfolio portfolio,
        boolean allActionStepsFinished,
        int firstTryCorrectCount,
        int exhaustedCount, List<StepFinalResult> steps) {
    public ReplayResult {
        outcomes = List.copyOf(outcomes);
        steps = List.copyOf(steps);
    }
}
