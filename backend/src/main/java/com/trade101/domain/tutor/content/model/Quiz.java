package com.trade101.domain.tutor.content.model;

import java.util.List;

public record Quiz(int passScore, QuizFinalFeedback finalFeedback, List<Question> questions) {
    public Quiz {
        questions = List.copyOf(questions);
    }
}
