package com.trade101.domain.tutor.content.model;

import java.util.List;

public record Tutorial(
        String id,
        int order,
        String title,
        String description,
        List<String> concepts,
        int estimatedMinutes,
        Scenario scenario,
        List<Step> steps,
        Quiz quiz,
        LearningArea area) {
    public Tutorial {
        concepts = List.copyOf(concepts);
        steps = List.copyOf(steps);
        if (id != null && id.matches("tutorial-0[123]")) {
            steps = steps.stream().map(step -> step.type() == StepType.ACTION && step.guided() == null
                    ? step.withGuidance() : step).toList();
        }
    }
}
