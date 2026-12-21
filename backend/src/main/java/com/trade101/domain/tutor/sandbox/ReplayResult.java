package com.trade101.domain.tutor.sandbox;

import java.util.List;

public record ReplayResult(
        List<StepOutcome> outcomes,
        SandboxPortfolio portfolio,
        boolean allActionStepsFinished,
        int firstTryCorrectCount,
        int exhaustedCount) {
    public ReplayResult {
        outcomes = List.copyOf(outcomes);
    }
}
