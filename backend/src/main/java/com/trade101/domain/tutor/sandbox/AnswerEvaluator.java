package com.trade101.domain.tutor.sandbox;

import com.trade101.domain.tutor.content.model.AnswerSpec;
import com.trade101.domain.tutor.content.model.ExpectedAnswer;
import com.trade101.domain.tutor.content.model.Material;
import com.trade101.domain.tutor.content.model.Step;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.stream.Stream;

public final class AnswerEvaluator {
    public Answer expected(Step step, PortfolioValuation valuation) {
        AnswerSpec spec = step.answerSpec();
        ExpectedAnswer key = step.expectedAnswer();
        BigDecimal value = key.value();
        if (spec.type() == AnswerSpec.Type.NUMBER && step.material().source() == Material.Source.PORTFOLIO) {
            value = BalanceField.resolve(key.field()).value(valuation, step.material().data().symbol());
        }
        return new Answer(spec.type(), key.targetId(), key.choiceId(), value, spec.unit());
    }

    public boolean matches(Step step, Answer input, Answer expected) {
        AnswerSpec spec = step.answerSpec();
        if (input == null || input.type() != spec.type()) {
            throw new ActionLogViolation("답변 유형 불일치");
        }
        long count = Stream.of(input.targetId(), input.choiceId(), input.value()).filter(Objects::nonNull).count();
        if (count == 0) {
            throw new InvalidAnswer("답을 입력해 주세요.");
        }
        if (count > 1) {
            throw new InvalidAnswer("답을 하나만 제출해 주세요.");
        }
        if (!Objects.equals(spec.unit(), input.unit())) {
            throw new InvalidAnswer("문항에 표시된 단위로 입력해 주세요.");
        }
        return switch (spec.type()) {
            case SELECT -> {
                if (spec.targets().stream().noneMatch(target -> target.id().equals(input.targetId()))) {
                    throw new InvalidAnswer("현재 문항에 있는 항목을 선택해 주세요.");
                }
                yield input.targetId().equals(expected.targetId());
            }
            case CHOICE -> {
                if (spec.choices().stream().noneMatch(choice -> choice.id().equals(input.choiceId()))) {
                    throw new InvalidAnswer("현재 문항에 있는 항목을 선택해 주세요.");
                }
                yield input.choiceId().equals(expected.choiceId());
            }
            case NUMBER -> {
                if (input.value() == null) {
                    throw new InvalidAnswer("답을 입력해 주세요.");
                }
                yield input.value().compareTo(expected.value()) == 0;
            }
        };
    }
}
