package com.trade101.domain.tutor.sandbox;

import java.util.List;

public record ReplayResult(
        List<StepOutcome> outcomes,
        SandboxPortfolio portfolio,
        boolean allPracticesFinished,
        List<StepFinalResult> steps) {
    public ReplayResult {
        outcomes = List.copyOf(outcomes);
        steps = List.copyOf(steps);
    }

    public int firstTryCorrectCount() {
        return (int) steps.stream().filter(StepFinalResult::firstTryCorrect).count();
    }

    public int exhaustedCount() {
        return (int) steps.stream().filter(step -> step.finalResult() == StepFinalResult.FinalResult.EXHAUSTED).count();
    }
}
