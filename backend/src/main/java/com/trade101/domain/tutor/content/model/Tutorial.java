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
        Quiz quiz) {
    public Tutorial {
        concepts = List.copyOf(concepts);
        steps = List.copyOf(steps);
    }
}
