package com.trade101.domain.tutor.dto;

import java.util.List;

public record QuizAttemptResponse(Long attemptId, int score, int questionCount, boolean passed,
        List<QuizResultResponse> results, FinalFeedbackResponse finalFeedback) {
    public QuizAttemptResponse {
        results = List.copyOf(results);
    }
}
