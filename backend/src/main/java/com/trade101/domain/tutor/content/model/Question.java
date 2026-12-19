package com.trade101.domain.tutor.content.model;

import java.util.List;

public record Question(
        String id,
        String concept,
        String question,
        List<Choice> choices,
        String answerId,
        String explanation) {
    public Question {
        choices = List.copyOf(choices);
    }
}
