package com.trade101.domain.tutor.dto;

import java.util.List;

public record QuizResponse(int passScore, List<QuizQuestionResponse> questions) {
    public QuizResponse {
        questions = List.copyOf(questions);
    }
}
