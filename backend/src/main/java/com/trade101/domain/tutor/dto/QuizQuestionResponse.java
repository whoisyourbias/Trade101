package com.trade101.domain.tutor.dto;

import java.util.List;

public record QuizQuestionResponse(String id, String concept, String question, List<ChoiceResponse> choices) {
    public QuizQuestionResponse {
        choices = List.copyOf(choices);
    }
}
