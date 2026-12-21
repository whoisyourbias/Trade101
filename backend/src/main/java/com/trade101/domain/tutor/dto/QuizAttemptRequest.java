package com.trade101.domain.tutor.dto;

import java.util.List;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

public record QuizAttemptRequest(@NotNull List<@NotNull @Valid QuizAnswerRequest> answers) {
}
