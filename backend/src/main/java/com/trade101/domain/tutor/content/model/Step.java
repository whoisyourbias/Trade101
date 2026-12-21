package com.trade101.domain.tutor.content.model;

import com.fasterxml.jackson.annotation.JsonInclude;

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
        StepFeedback feedback,
        Boolean guided,
        Material material,
        AnswerSpec answerSpec,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        ExpectedAnswer expectedAnswer) {
    public Step {
        if (allowedActions != null) {
            allowedActions = Set.copyOf(allowedActions);
        }
        if (expected != null) {
            expected = List.copyOf(expected);
        }
    }

    Step withGuidance() {
        return new Step(id, type, tick, concept, instruction, allowedActions, expected, solution, feedback,
                true, material, answerSpec, expectedAnswer);
    }
}
