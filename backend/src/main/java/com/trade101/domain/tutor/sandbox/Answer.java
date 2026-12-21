package com.trade101.domain.tutor.sandbox;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.trade101.domain.tutor.content.model.AnswerSpec;
import java.math.BigDecimal;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record Answer(AnswerSpec.Type type, String targetId, String choiceId, BigDecimal value, String unit) {
}
