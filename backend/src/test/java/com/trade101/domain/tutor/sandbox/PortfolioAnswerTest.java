package com.trade101.domain.tutor.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.domain.tutor.content.model.AnswerSpec;
import com.trade101.domain.tutor.content.model.ExpectedAnswer;
import com.trade101.domain.tutor.content.model.Material;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.support.PortfolioScenarios;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PortfolioAnswerTest {
    @ParameterizedTest
    @DisplayName("4-1 잔고에 표시한 숫자로 판정하고 단위와 누락을 검사한다")
    @CsvSource({"averagePrice,원,8500,9000", "marketValue,원,360000,420000", "returnRate,%,5.880,5.882",
            "marketValue,원,18446744073709551614,18446744073709551615"})
    void matches_distinguishesValues_dynamicBalance(String field, String unit, String right, String wrong) {
        // given
        boolean large = right.length() > 15;
        var tutorial = large ? PortfolioScenarios.single(2, 1L, Long.MAX_VALUE)
                : PortfolioScenarios.single(400000, 10000L, 8000L, 9000L);
        var valuation = large
                ? PortfolioValuationTest.evaluate(tutorial, PortfolioScenarios.buy(0, 2), PortfolioScenarios.hold(1))
                : PortfolioValuationTest.evaluate(tutorial, PortfolioScenarios.buy(0, 10),
                        PortfolioScenarios.buy(1, 30), PortfolioScenarios.hold(2));
        var step = new Step("answer", StepType.ANSWER, large ? 1 : 2, "market-value", "잔고", null, null, null,
                null, false, new Material(Material.Kind.BALANCE, Material.Source.PORTFOLIO,
                new Material.Data(null, "AAA")), new AnswerSpec(AnswerSpec.Type.NUMBER, null, null, unit),
                new ExpectedAnswer(null, null, null, field));
        var evaluator = new AnswerEvaluator();

        // when
        Answer expected = evaluator.expected(step, valuation);

        // then
        assertThat(evaluator.matches(step, number(right, unit), expected)).isTrue();
        assertThat(evaluator.matches(step, number(wrong, unit), expected)).isFalse();
        assertThatThrownBy(() -> evaluator.matches(step, number(right, "주"), expected)).isInstanceOf(InvalidAnswer.class);
        assertThatThrownBy(() -> evaluator.matches(step, number(null, unit), expected)).isInstanceOf(InvalidAnswer.class);
    }

    private Answer number(String value, String unit) {
        return new Answer(AnswerSpec.Type.NUMBER, null, null, value == null ? null : new BigDecimal(value), unit);
    }
}
