package com.trade101.domain.tutor.support;

import com.trade101.domain.tutor.content.model.ActionType;
import com.trade101.domain.tutor.content.model.Choice;
import com.trade101.domain.tutor.content.model.Concept;
import com.trade101.domain.tutor.content.model.ExpectedAction;
import com.trade101.domain.tutor.content.model.IntRange;
import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.content.model.OrderType;
import com.trade101.domain.tutor.content.model.Question;
import com.trade101.domain.tutor.content.model.Quiz;
import com.trade101.domain.tutor.content.model.QuizFinalFeedback;
import com.trade101.domain.tutor.content.model.Scenario;
import com.trade101.domain.tutor.content.model.ScenarioStock;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.StepFeedback;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.sandbox.SandboxAction;
import java.util.List;
import java.util.Set;

public final class TutorContentFixtures {
    private TutorContentFixtures() {
    }

    public static List<Concept> concepts() {
        return List.of(new Concept("market-order", "시장가 주문", "현재 가격으로 즉시 체결하는 주문", null));
    }

    public static TutorialBuilder tutorial() {
        return new TutorialBuilder();
    }

    public static StepBuilder actionStep() {
        return new StepBuilder();
    }

    public static class TutorialBuilder {
        private String id = "tutorial-test";
        private int order = 1;
        private String title = "테스트 튜토리얼";
        private String description = "시장가 매수 후 매도";
        private List<String> concepts = List.of("market-order");
        private int estimatedMinutes = 5;
        private Scenario scenario = new Scenario(100_000L,
                List.of(new ScenarioStock("AAA", "가상전자", List.of(10_000L, 11_000L, 9_000L, 12_000L))));
        private List<Step> steps = List.of(
                actionStep().build(),
                actionStep().id("s2").tick(3)
                        .expected(List.of(new ExpectedAction(ActionType.SELL, "AAA", OrderType.MARKET,
                                new IntRange(1, 1), null)))
                        .solution(new SandboxAction("s2", ActionType.SELL, "AAA", OrderType.MARKET, 1, null))
                        .build());
        private Quiz quiz = new Quiz(1, new QuizFinalFeedback("통과했어요.", "다시 익혀 보세요."), List.of(
                new Question("q1", "market-order", "즉시 체결되는 주문은 무엇인가요?", List.of(
                        new Choice("a", "시장가 주문"), new Choice("b", "현재가보다 낮은 지정가 매수"),
                        new Choice("c", "관망"), new Choice("d", "현재가보다 높은 지정가 매도")),
                        "a", "시장가 주문은 현재 가격으로 즉시 체결돼요.")));

        public TutorialBuilder id(String id) {
            this.id = id;
            return this;
        }

        public TutorialBuilder order(int order) {
            this.order = order;
            return this;
        }

        public TutorialBuilder title(String title) {
            this.title = title;
            return this;
        }

        public TutorialBuilder description(String description) {
            this.description = description;
            return this;
        }

        public TutorialBuilder concepts(List<String> concepts) {
            this.concepts = concepts;
            return this;
        }

        public TutorialBuilder estimatedMinutes(int estimatedMinutes) {
            this.estimatedMinutes = estimatedMinutes;
            return this;
        }

        public TutorialBuilder scenario(Scenario scenario) {
            this.scenario = scenario;
            return this;
        }

        public TutorialBuilder steps(List<Step> steps) {
            this.steps = steps;
            return this;
        }

        public TutorialBuilder quiz(Quiz quiz) {
            this.quiz = quiz;
            return this;
        }

        public Tutorial build() {
            return new Tutorial(id, order, title, description, concepts, estimatedMinutes, scenario, steps, quiz, LearningArea.BASIC);
        }
    }

    public static class StepBuilder {
        private String id = "s1";
        private StepType type = StepType.ACTION;
        private int tick = 0;
        private String concept = "market-order";
        private String instruction = "시장가로 한 주 주문해 보세요.";
        private Set<ActionType> allowedActions = Set.of(ActionType.BUY, ActionType.SELL, ActionType.HOLD);
        private List<ExpectedAction> expected = List.of(new ExpectedAction(ActionType.BUY, "AAA", OrderType.MARKET,
                new IntRange(1, 1), null));
        private SandboxAction solution = new SandboxAction("s1", ActionType.BUY, "AAA", OrderType.MARKET, 1, null);
        private StepFeedback feedback = new StepFeedback("정답이에요.", "다시 시도해 보세요.", "시장가 주문을 적용했어요.");

        public StepBuilder id(String id) {
            this.id = id;
            return this;
        }

        public StepBuilder type(StepType type) {
            this.type = type;
            return this;
        }

        public StepBuilder tick(int tick) {
            this.tick = tick;
            return this;
        }

        public StepBuilder concept(String concept) {
            this.concept = concept;
            return this;
        }

        public StepBuilder instruction(String instruction) {
            this.instruction = instruction;
            return this;
        }

        public StepBuilder allowedActions(Set<ActionType> allowedActions) {
            this.allowedActions = allowedActions;
            return this;
        }

        public StepBuilder expected(List<ExpectedAction> expected) {
            this.expected = expected;
            return this;
        }

        public StepBuilder solution(SandboxAction solution) {
            this.solution = solution;
            return this;
        }

        public StepBuilder feedback(StepFeedback feedback) {
            this.feedback = feedback;
            return this;
        }

        public Step build() {
            return new Step(id, type, tick, concept, instruction, allowedActions, expected, solution, feedback,
                    type == StepType.INFO ? null : true, null, null, null);
        }
    }
}
