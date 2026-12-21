package com.trade101.domain.tutor.dto;


public record QuizResultResponse(String questionId, String choiceId, boolean correct, String answerId, String explanation) {
}
