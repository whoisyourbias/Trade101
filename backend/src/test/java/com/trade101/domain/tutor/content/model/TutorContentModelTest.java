package com.trade101.domain.tutor.content.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.domain.tutor.content.TutorContentLoader;
import com.trade101.domain.tutor.sandbox.SandboxAction;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class TutorContentModelTest {

    @Test
    @DisplayName("입력 컬렉션과 조회 컬렉션을 통해 콘텐츠를 변경할 수 없다")
    void constructor_preservesImmutableContent_mutableCollectionsProvided() {
        // given
        List<Long> prices = new ArrayList<>(List.of(10_000L));
        ScenarioStock stock = new ScenarioStock("AAA", "가상전자", prices);
        List<ScenarioStock> stocks = new ArrayList<>(List.of(stock));
        Scenario scenario = new Scenario(1_000_000L, stocks);
        Set<ActionType> allowedActions = new HashSet<>(Set.of(ActionType.BUY, ActionType.HOLD));
        ExpectedAction expectedAction = new ExpectedAction(ActionType.BUY, "AAA", OrderType.MARKET,
                new IntRange(1, 10), null);
        List<ExpectedAction> expected = new ArrayList<>(List.of(expectedAction));
        SandboxAction solution = new SandboxAction("s1", ActionType.BUY, "AAA", OrderType.MARKET, 5, null);
        Step step = new Step("s1", StepType.ACTION, 0, "market-order", "매수해 보세요.",
                allowedActions, expected, solution, new StepFeedback("정답", "재시도", "모범 행동"), true, null, null, null);
        List<Step> steps = new ArrayList<>(List.of(step));
        Choice choice = new Choice("a", "시장가 주문");
        List<Choice> choices = new ArrayList<>(List.of(choice));
        Question question = new Question("q1", "market-order", "즉시 매수하는 주문은?", choices, "a", "해설");
        List<Question> questions = new ArrayList<>(List.of(question));
        Quiz quiz = new Quiz(1, new QuizFinalFeedback("통과", "복습"), questions);
        List<String> concepts = new ArrayList<>(List.of("market-order"));
        Tutorial tutorial = new Tutorial("tutorial-01", 1, "첫 매수", "설명", concepts, 10, scenario, steps, quiz, LearningArea.BASIC);

        // when
        prices.clear();
        stocks.clear();
        allowedActions.clear();
        expected.clear();
        steps.clear();
        choices.clear();
        questions.clear();
        concepts.clear();

        // then
        assertThat(tutorial.concepts()).containsExactly("market-order");
        assertThat(tutorial.steps()).containsExactly(step);
        assertThat(scenario.stocks()).containsExactly(stock);
        assertThat(stock.prices()).containsExactly(10_000L);
        assertThat(step.allowedActions()).containsExactlyInAnyOrder(ActionType.BUY, ActionType.HOLD);
        assertThat(step.expected()).containsExactly(expectedAction);
        assertThat(quiz.questions()).containsExactly(question);
        assertThat(question.choices()).containsExactly(choice);
        List<Runnable> mutations = List.of(
                () -> tutorial.concepts().clear(), () -> tutorial.steps().clear(),
                () -> scenario.stocks().clear(), () -> stock.prices().clear(),
                () -> step.allowedActions().clear(), () -> step.expected().clear(),
                () -> quiz.questions().clear(), () -> question.choices().clear());
        mutations.forEach(mutation -> assertThatThrownBy(mutation::run)
                .isInstanceOf(UnsupportedOperationException.class));
    }

    @Test
    @DisplayName("INFO 단계와 HOLD 행동의 생략한 선택 필드는 null로 읽힌다")
    void readValue_preservesAbsentFields_infoStepAndHoldAction() {
        // given
        JsonMapper objectMapper = JsonMapper.builder().build();
        String stepJson = """
                {"id":"s1","type":"INFO","tick":0,"concept":"market-order","instruction":"안내"}
                """;
        String actionJson = """
                {"stepId":"s2","action":"HOLD"}
                """;

        // when
        Step step = objectMapper.readValue(stepJson, Step.class);
        SandboxAction action = objectMapper.readValue(actionJson, SandboxAction.class);

        // then
        assertThat(step.allowedActions()).isNull();
        assertThat(step.expected()).isNull();
        assertThat(step.solution()).isNull();
        assertThat(step.feedback()).isNull();
        assertThat(action).isEqualTo(new SandboxAction("s2", ActionType.HOLD, null, null, null, null));
    }

    @Test
    @DisplayName("지정가와 가격 범위는 int 최댓값을 넘는 원화 금액을 보존한다")
    void readValue_preservesLongPrices_limitOrderAboveIntegerMaximum() {
        // given
        JsonMapper objectMapper = JsonMapper.builder().build();
        String stepJson = """
                {"id":"s2","type":"ACTION","tick":0,"concept":"limit-order","instruction":"매수",
                 "allowedActions":["BUY"],
                 "expected":[{"action":"BUY","quantity":{"min":1,"max":5},
                              "limitPrice":{"min":3000000000,"max":4000000000}}],
                 "solution":{"stepId":"s2","action":"BUY","symbol":"AAA","orderType":"LIMIT",
                             "quantity":1,"limitPrice":3500000000},
                 "feedback":{"correct":"정답","incorrect":"재시도","exhausted":"모범 행동"}}
                """;

        // when
        Step step = objectMapper.readValue(stepJson, Step.class);
        Step roundTrip = objectMapper.readValue(objectMapper.writeValueAsString(step), Step.class);

        // then
        assertThat(step.expected().get(0).limitPrice()).isEqualTo(new IntRange(3_000_000_000L, 4_000_000_000L));
        assertThat(step.solution().limitPrice()).isEqualTo(3_500_000_000L);
        assertThat(roundTrip).isEqualTo(step);
    }

    @Test
    @DisplayName("기존 01~03 수업은 영역을 가지며 안내를 제외한 실습에 따라 하기 기본값을 사용한다")
    void loadTutorials_defaultsGuided_legacyLessons() {
        // given
        var loader = new TutorContentLoader(JsonMapper.builder().build());

        // when
        var lessons = loader.loadTutorials().stream()
                .filter(tutorial -> List.of("tutorial-01", "tutorial-02", "tutorial-03").contains(tutorial.id()))
                .toList();

        // then
        assertThat(lessons).extracting(Tutorial::area).containsExactlyInAnyOrder(
                LearningArea.BASIC, LearningArea.PORTFOLIO, LearningArea.SETTLEMENT);
        assertThat(lessons).flatExtracting(Tutorial::steps)
                .filteredOn(step -> step.type() == StepType.ACTION).allMatch(step -> step.guided());
        assertThat(StepType.valueOf("ANSWER")).isEqualTo(StepType.ANSWER);
    }
}
