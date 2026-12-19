package com.trade101.domain.tutor.content.model;

import com.trade101.domain.tutor.sandbox.SandboxAction;
import java.util.List;
import java.util.Set;

public record Step(
        String id,
        StepType type,
        int tick,
        String concept,
        String instruction,
        Set<ActionType> allowedActions,
        List<ExpectedAction> expected,
        SandboxAction solution,
        StepFeedback feedback) {
    public Step {
        if (allowedActions != null) {
            allowedActions = Set.copyOf(allowedActions);
        }
        if (expected != null) {
            expected = List.copyOf(expected);
        }
    }
}
