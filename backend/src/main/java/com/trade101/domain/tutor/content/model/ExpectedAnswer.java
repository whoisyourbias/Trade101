package com.trade101.domain.tutor.content.model;

import java.math.BigDecimal;

public record ExpectedAnswer(String targetId, String choiceId, BigDecimal value, String field) {
}
