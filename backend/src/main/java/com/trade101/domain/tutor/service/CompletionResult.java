package com.trade101.domain.tutor.service;

import com.trade101.domain.tutor.sandbox.StepFinalResult;
import java.util.List;

record CompletionResult(Long completionId, List<StepFinalResult> steps) {
    CompletionResult {
        steps = List.copyOf(steps);
    }
}
