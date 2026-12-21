package com.trade101.domain.tutor.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.domain.tutor.content.PracticeCatalog;
import com.trade101.domain.tutor.content.model.AnswerSpec;
import com.trade101.domain.tutor.content.model.AnswerSpec.Type;
import com.trade101.domain.tutor.content.model.ExpectedAnswer;
import com.trade101.domain.tutor.content.model.Material;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.support.PortfolioScenarios;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class AnswerEvaluatorTest {
    @Test
    @DisplayName("4-3 고정 예시의 매입가 기준 수익률은 회원별 수익률이 달라도 같은 값으로 채점한다")
    void matches_usesExampleReturnRate_differentMemberPortfolios() {
        // given
        var quote = JsonMapper.builder().build().readTree("""
                {"id":"rebound","price":7500,"previousClose":5000,"changeRate":50}
                """);
        var material = new Material(Material.Kind.QUOTE, Material.Source.EXAMPLE,
                new Material.Data(List.of(quote), null));
        var step = new Step("return", StepType.ANSWER, 2, "return-rate",
                "예시에서 10,000원에 매수한 주식의 현재 수익률은 얼마인가요?",
                null, null, null, null, false, material, new AnswerSpec(Type.NUMBER, null, null, "%"),
                new ExpectedAnswer(null, null, new BigDecimal("-25"), null));
        var tutorial = PortfolioScenarios.single(20000, 15000L, 5000L, 7500L);
        var loss = PortfolioValuationTest.evaluate(tutorial, PortfolioScenarios.buy(0, 1),
                PortfolioScenarios.hold(1), PortfolioScenarios.hold(2));
        var gain = PortfolioValuationTest.evaluate(tutorial, PortfolioScenarios.hold(0),
                PortfolioScenarios.buy(1, 1), PortfolioScenarios.hold(2));
        var evaluator = new AnswerEvaluator();
        var example = new Answer(Type.NUMBER, null, null, new BigDecimal("-25"), "%");

        // when
        var lossKey = evaluator.expected(step, loss);
        var gainKey = evaluator.expected(step, gain);

        // then
        assertThat(loss.totalReturnRate()).isEqualByComparingTo("-50");
        assertThat(gain.totalReturnRate()).isEqualByComparingTo("50");
        assertThat(lossKey).isEqualTo(gainKey);
        assertThat(evaluator.matches(step, example, lossKey)).isTrue();
        assertThat(evaluator.matches(step, example, gainKey)).isTrue();
        assertThat(evaluator.matches(step, new Answer(Type.NUMBER, null, null, loss.totalReturnRate(), "%"), lossKey))
                .isFalse();
        assertThat(evaluator.matches(step, new Answer(Type.NUMBER, null, null, gain.totalReturnRate(), "%"), gainKey))
                .isFalse();
    }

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
