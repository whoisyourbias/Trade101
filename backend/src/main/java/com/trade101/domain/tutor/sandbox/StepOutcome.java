package com.trade101.domain.tutor.sandbox;

public record StepOutcome(
        String stepId,
        int attempt,
        StepResult result,
        SandboxAction appliedSolution,
        RejectionReason rejectionReason,
        Answer revealedAnswer) {
    public StepOutcome(String stepId, int attempt, StepResult result, SandboxAction appliedSolution,
            RejectionReason rejectionReason) {
        this(stepId, attempt, result, appliedSolution, rejectionReason, null);
    }
}
