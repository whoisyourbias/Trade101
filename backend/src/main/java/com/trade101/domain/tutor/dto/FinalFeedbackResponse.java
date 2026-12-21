package com.trade101.domain.tutor.dto;

import java.util.List;

public record FinalFeedbackResponse(String message, List<ConceptResponse> reviewConcepts, String source) {
    public FinalFeedbackResponse {
        reviewConcepts = List.copyOf(reviewConcepts);
    }
}
