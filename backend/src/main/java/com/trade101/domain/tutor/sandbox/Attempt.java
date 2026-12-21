package com.trade101.domain.tutor.sandbox;

public sealed interface Attempt permits SandboxAction, Attempt.Submission {
    String stepId();

    record Submission(String stepId, Answer answer) implements Attempt {
    }
}
