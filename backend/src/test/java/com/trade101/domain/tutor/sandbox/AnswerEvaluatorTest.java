package com.trade101.domain.tutor.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.domain.tutor.content.PracticeCatalog;
import com.trade101.domain.tutor.content.model.AnswerSpec.Type;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AnswerEvaluatorTest {
    @Test
    @DisplayName("수치의 자릿수는 무시하고 빈칸과 잘못된 단위는 거부한다")
    void matches_comparesDecimals_numberAnswer() {
        // given
        var step = PracticeCatalog.load().findTutorial("t25").orElseThrow().steps().get(2);
        var evaluator = new AnswerEvaluator();
        var expected = evaluator.expected(step, null);

        // when
        boolean correct = evaluator.matches(step, new Answer(Type.NUMBER, null, null, new BigDecimal("0.0"), "주"), expected);

        // then
        assertThat(correct).isTrue();
        assertThatThrownBy(() -> evaluator.matches(step, new Answer(Type.NUMBER, null, null, null, "주"), expected))
                .isInstanceOf(InvalidAnswer.class);
        assertThatThrownBy(() -> evaluator.matches(step, new Answer(Type.NUMBER, null, null, BigDecimal.ZERO, "원"), expected))
                .isInstanceOf(InvalidAnswer.class);
    }

    @Test
    @DisplayName("값이 같은 보유·가용 수량도 선택 항목이 다르면 오답이며 숫자 6과 6.0은 같다")
    void matches_distinguishesTarget_equalNumbers() {
        // given
        var tutorial = PracticeCatalog.load().findTutorial("live").orElseThrow();
        var steps = tutorial.steps();
        var portfolio = new SandboxPortfolio(2, 40000, 0,
                java.util.List.of(new Holding("AAA", 6, 0, ExactAmount.of(60000))), java.util.List.of(), ExactAmount.ZERO);
        var evaluator = new AnswerEvaluator();
        var selected = new Answer(Type.SELECT, "availableQuantity", null, null, null);
        var numeric = new Answer(Type.NUMBER, null, null, new BigDecimal("6.0"), "주");

        // when
        var valuation = PortfolioValuation.evaluate(tutorial.scenario(), portfolio);
        var target = evaluator.expected(steps.get(2), valuation);
        var number = evaluator.expected(steps.get(1), valuation);

        // then
        assertThat(evaluator.matches(steps.get(2), selected, target)).isFalse();
        assertThat(evaluator.matches(steps.get(1), numeric, number)).isTrue();
    }
}
