package com.trade101.domain.tutor.sandbox;

public record StepOutcome(
        String stepId,
        int attempt,
        StepResult result,
        SandboxAction appliedSolution,
        RejectionReason rejectionReason) {
}
