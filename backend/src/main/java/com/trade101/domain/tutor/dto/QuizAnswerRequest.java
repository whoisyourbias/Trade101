package com.trade101.domain.tutor.dto;

import jakarta.validation.constraints.NotBlank;

public record QuizAnswerRequest(@NotBlank String questionId, @NotBlank String choiceId) {
}
