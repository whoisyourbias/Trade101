package com.trade101.domain.tutor.sandbox;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.trade101.domain.tutor.content.model.AnswerSpec;
import java.math.BigDecimal;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record Answer(AnswerSpec.Type type, String targetId, String choiceId,
        @JsonDeserialize(using = NumberValue.class) BigDecimal value, String unit) {
    public static final class NumberValue extends ValueDeserializer<BigDecimal> {
        @Override
        public BigDecimal deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.currentToken().isNumeric()) {
                return context.reportInputMismatch(BigDecimal.class, "수치 답변은 JSON 숫자로 제출해 주세요.");
            }
            return parser.getDecimalValue();
        }
    }
}
