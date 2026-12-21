package com.trade101.domain.tutor.content;

import com.trade101.domain.tutor.content.model.AnswerSpec;
import com.trade101.domain.tutor.content.model.Choice;
import com.trade101.domain.tutor.content.model.Concept;
import com.trade101.domain.tutor.content.model.ExpectedAction;
import com.trade101.domain.tutor.content.model.ExpectedAnswer;
import com.trade101.domain.tutor.content.model.IntRange;
import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.content.model.Material;
import com.trade101.domain.tutor.content.model.Question;
import com.trade101.domain.tutor.content.model.ScenarioStock;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.sandbox.ActionLogViolation;
import com.trade101.domain.tutor.sandbox.BalanceField;
import com.trade101.domain.tutor.sandbox.ReplayResult;
import com.trade101.domain.tutor.sandbox.SandboxAction;
import com.trade101.domain.tutor.sandbox.StepOutcome;
import com.trade101.domain.tutor.sandbox.StepResult;
import com.trade101.domain.tutor.sandbox.TutorialSandbox;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;

public class TutorContentValidator {
    private static final int PRACTICE_ID_MAX_LENGTH = 50;

    public void validate(List<Concept> concepts, List<TutorialSource> sources) {
        Map<String, Concept> conceptsById = new HashMap<>();
        for (Concept concept : concepts) {
            require(hasText(concept.id()) && conceptsById.putIfAbsent(concept.id(), concept) == null,
                    "concepts.json/" + concept.id(), "개념 ID 중복 또는 누락");
            require(concept.area() == null || LearningArea.fromCode(concept.area()).isPresent(),
                    "concepts.json/" + concept.id(), "알 수 없는 영역: " + concept.area());
        }

        Set<String> tutorialIds = new HashSet<>();
        Set<Integer> orders = new HashSet<>();
        for (TutorialSource source : sources) {
            Tutorial tutorial = source.tutorial();
            String location = source.filename() + " [" + tutorial.id() + "]";
            requireUnique(tutorialIds, tutorial.id(), location, "튜토리얼 ID 중복 또는 누락");
            require(orders.add(tutorial.order()), location, "튜토리얼 order 중복");
            require(tutorial.id().length() <= 50, location, "튜토리얼 ID 50자 초과");
            require(tutorial.area() != null, location, "area 누락");
            require(hasDisplayText(tutorial.title()), location, "제목 누락");
            require(hasDisplayText(tutorial.description()), location, "소개 누락");
            require(tutorial.estimatedMinutes() >= 1, location, "estimatedMinutes는 1 이상");
            validateConceptReferences(tutorial, conceptsById, location);
            validatePricesAndTicks(tutorial, location);
            validateSteps(tutorial, location);
            validateQuiz(tutorial, location);
            validateSolutionPath(tutorial, location);
        }
    }

    private boolean hasDisplayText(String value) {
        return value != null && value.codePoints().anyMatch(code ->
                !Character.isWhitespace(code) && !Character.isSpaceChar(code));
    }

    private void validateConceptReferences(Tutorial tutorial, Map<String, Concept> conceptsById, String location) {
        for (String conceptId : tutorial.concepts()) {
            Concept concept = conceptsById.get(conceptId);
            require(concept != null, location, "없는 개념 참조: " + conceptId);
            require(hasDisplayText(concept.name()), location, "개념 이름 누락: " + conceptId);
        }
        for (Step step : tutorial.steps()) {
            String stepLocation = location + "/" + step.id();
            require(conceptsById.containsKey(step.concept()), stepLocation, "없는 개념 참조: " + step.concept());
            if (step.type() != StepType.INFO) {
                require(step.concept().codePointCount(0, step.concept().length()) <= PRACTICE_ID_MAX_LENGTH,
                        stepLocation, "개념 ID 50자 초과");
            }
        }
        require(tutorial.quiz() != null, location, "quiz 누락");
        for (Question question : tutorial.quiz().questions()) {
            require(conceptsById.containsKey(question.concept()), location + "/" + question.id(),
                    "없는 개념 참조: " + question.concept());
        }
    }

    private void validatePricesAndTicks(Tutorial tutorial, String location) {
        require(tutorial.scenario() != null, location, "scenario 누락");
        require(!tutorial.scenario().stocks().isEmpty(), location, "시나리오 종목 누락");
        int priceCount = tutorial.scenario().stocks().get(0).prices().size();
        require(priceCount > 0, location, "prices 길이는 1 이상");
        Set<String> symbols = new HashSet<>();
        for (ScenarioStock stock : tutorial.scenario().stocks()) {
            String stockLocation = location + "/" + stock.symbol();
            requireUnique(symbols, stock.symbol(), stockLocation, "종목 ID 중복 또는 누락");
            require(stock.prices().size() == priceCount, stockLocation, "prices 길이 불일치");
            require(stock.prices().stream().allMatch(price -> price > 0), stockLocation, "가격은 양수");
        }
        int previousTick = 0;
        for (Step step : tutorial.steps()) {
            String stepLocation = location + "/" + step.id();
            require(step.tick() >= 0 && step.tick() < priceCount, stepLocation, "tick 범위 위반");
            require(step.tick() >= previousTick, stepLocation, "tick 감소");
            previousTick = step.tick();
        }
    }

    private void validateSteps(Tutorial tutorial, String location) {
        Set<String> stepIds = new HashSet<>();
        Set<String> symbols = new HashSet<>();
        for (ScenarioStock stock : tutorial.scenario().stocks()) {
            symbols.add(stock.symbol());
        }
        for (Step step : tutorial.steps()) {
            String stepLocation = location + "/" + step.id();
            requireUnique(stepIds, step.id(), stepLocation, "단계 ID 중복 또는 누락");
            require(step.type() != null, stepLocation, "단계 type 누락");
            require(hasText(step.instruction()), stepLocation, "안내 누락");
            if (step.type() != StepType.ANSWER) {
                require(step.material() == null && step.answerSpec() == null && step.expectedAnswer() == null,
                        stepLocation, "자료 필드는 ANSWER 전용");
            }
            if (step.type() == StepType.INFO) {
                validateInfoFields(step, stepLocation);
            } else {
                require(step.id().codePointCount(0, step.id().length()) <= PRACTICE_ID_MAX_LENGTH,
                        stepLocation, "단계 ID 50자 초과");
                require(step.guided() != null, stepLocation, "guided 누락");
                if (step.type() == StepType.ANSWER) {
                    require(step.material() != null && step.answerSpec() != null && step.expectedAnswer() != null,
                            stepLocation, "ANSWER 자료·입력·정답 누락");
                    require(step.solution() == null && step.allowedActions() == null, stepLocation, "ANSWER 주문 금지");
                    validateAnswer(step, symbols, stepLocation);
                    validateFeedback(step, stepLocation);
                } else {
                    validateActionFields(step, stepLocation);
                    validateExpectedActions(step, symbols, stepLocation);
                    validateSolutionAction(step, symbols, stepLocation);
                }
            }
        }
    }

    private void validateInfoFields(Step step, String location) {
        require(step.allowedActions() == null && step.expected() == null
                && step.solution() == null && step.feedback() == null && step.guided() == null, location, "INFO 판정 필드 금지");
    }

    private void validateActionFields(Step step, String location) {
        require(step.allowedActions() != null && !step.allowedActions().isEmpty(), location, "ACTION allowedActions 누락");
        require(step.expected() != null && !step.expected().isEmpty(), location, "ACTION expected 누락");
        require(step.solution() != null, location, "ACTION solution 누락");
        validateFeedback(step, location);
    }

    private void validateFeedback(Step step, String location) {
        require(step.feedback() != null && hasText(step.feedback().correct())
                && hasText(step.feedback().incorrect()) && hasText(step.feedback().exhausted()),
                location, step.type() + " feedback 세 문구 필요");
    }

    private void validateExpectedActions(Step step, Set<String> symbols, String location) {
        for (ExpectedAction expected : step.expected()) {
            require(expected.action() != null && step.allowedActions().contains(expected.action()),
                    location, "expected 허용 행동 위반");
            validateSymbol(expected.symbol(), symbols, location + "/expected");
            validateRange(expected.quantity(), location + "/expected.quantity");
            validateRange(expected.limitPrice(), location + "/expected.limitPrice");
        }
    }

    private void validateSolutionAction(Step step, Set<String> symbols, String location) {
        SandboxAction solution = step.solution();
        require(solution.action() != null && step.allowedActions().contains(solution.action()),
                location, "solution 허용 행동 위반");
        validateSymbol(solution.symbol(), symbols, location + "/solution");
    }

    private void validateSymbol(String symbol, Set<String> symbols, String location) {
        require(symbol == null || symbols.contains(symbol), location, "없는 종목: " + symbol);
    }

    private void validateRange(IntRange range, String location) {
        require(range == null || range.min() <= range.max(), location, "min > max");
    }

    private void validateQuiz(Tutorial tutorial, String location) {
        Set<String> questionIds = new HashSet<>();
        require(tutorial.quiz().passScore() >= 1
                && tutorial.quiz().passScore() <= tutorial.quiz().questions().size(), location, "passScore 범위 위반");
        for (Question question : tutorial.quiz().questions()) {
            String questionLocation = location + "/" + question.id();
            requireUnique(questionIds, question.id(), questionLocation, "문항 ID 중복 또는 누락");
            require(question.choices().size() == 4, questionLocation, "보기는 정확히 4개");
            Set<String> choiceIds = new HashSet<>();
            question.choices().forEach(choice ->
                    requireUnique(choiceIds, choice.id(), questionLocation, "보기 ID 중복 또는 누락"));
            require(choiceIds.contains(question.answerId()), questionLocation, "answerId가 보기에 없음");
        }
    }

    private void validateSolutionPath(Tutorial tutorial, String location) {
        long count = tutorial.steps().stream().filter(step -> step.type() != StepType.INFO).count();
        require(count > 0, location, "실습 단계 필요");
        ReplayResult result;
        try {
            result = new TutorialSandbox().replaySolutions(tutorial);
        } catch (ActionLogViolation exception) {
            throw new IllegalStateException(location + " 모범 행동 경로 위반: " + exception.getMessage(), exception);
        }
        for (StepOutcome outcome : result.outcomes()) {
            require(outcome.result() == StepResult.CORRECT, location + "/" + outcome.stepId(),
                    "solution은 expected를 만족하고 잔고로 실행 가능해야 함: " + outcome.result());
        }
        require(result.allPracticesFinished() && result.outcomes().size() == count,
                location, "모범 행동 경로의 모든 단계 완료 필요");
    }

    private void requireUnique(Set<String> ids, String id, String location, String rule) {
        require(hasText(id) && ids.add(id), location + "/" + id, rule);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private void require(boolean valid, String location, String rule) {
        if (!valid) {
            throw new IllegalStateException(location + " 콘텐츠 규칙 위반: " + rule);
        }
    }

    private void validateBalance(Step step, Set<String> symbols, String location) {
        Material material = step.material();
        if (material.source() != Material.Source.PORTFOLIO) {
            return;
        }
        require(material.kind() == Material.Kind.BALANCE && material.data() != null
                && material.data().rows() == null && symbols.contains(material.data().symbol()), location, "잔고 출처·종목 위반");
        if (step.answerSpec().type() == AnswerSpec.Type.NUMBER) {
            try {
                BalanceField field = BalanceField.resolve(step.expectedAnswer().field());
                require(field.unit().equals(step.answerSpec().unit()), location, "잔고 단위 불일치");
            } catch (IllegalArgumentException error) {
                throw new IllegalStateException(location + " 잔고 항목 위반", error);
            }
        }
    }

    private void validateAnswer(Step step, Set<String> symbols, String location) {
        Material material = step.material();
        ExpectedAnswer key = step.expectedAnswer();
        AnswerSpec spec = step.answerSpec();
        require(material.kind() != null && material.source() != null && material.data() != null,
                location, "자료 종류·출처·데이터 필요");
        require(spec.type() != null, location, "답변 유형 누락");
        boolean live = material.source() == Material.Source.PORTFOLIO;
        validateBalance(step, symbols, location);
        Map<String, JsonNode> rows;
        try {
            rows = live ? Map.of() : MaterialRows.validate(material);
        } catch (DateTimeParseException error) {
            throw new IllegalStateException(location + " 날짜 또는 시각 형식 위반");
        } catch (IllegalArgumentException error) {
            throw new IllegalStateException(location + " 자료 규칙 위반 " + error.getMessage());
        }
        require(Stream.of(key.targetId(), key.choiceId(), key.field(), key.value())
                .filter(Objects::nonNull).count() == 1, location, "정답은 하나만 허용");
        Set<String> ids = new HashSet<>();
        switch (spec.type()) {
            case SELECT -> {
                require(spec.targets() != null && spec.choices() == null && spec.unit() == null, location, "SELECT 형식");
                record Cell(String rowId, String field) {
                }
                Set<Cell> cells = new HashSet<>();
                for (AnswerSpec.Target target : spec.targets()) {
                    requireUnique(ids, target.id(), location, "선택 ID 중복 또는 누락");
                    require(hasText(target.label()) && hasText(target.field()) && hasText(target.rowId()),
                            location, "선택 항목 누락");
                    validateTarget(material, rows, target, location);
                    require(cells.add(new Cell(target.rowId(), target.field())), location, "선택 대상 중복");
                }
                require(ids.contains(key.targetId()), location, "선택할 수 없는 정답");
            }
            case CHOICE -> {
                require(spec.choices() != null && spec.targets() == null && spec.unit() == null, location, "CHOICE 형식");
                for (Choice choice : spec.choices()) {
                    requireUnique(ids, choice.id(), location, "보기 ID 중복 또는 누락");
                    require(hasText(choice.text()), location, "보기 문구 누락");
                }
                require(ids.contains(key.choiceId()), location, "보기에 없는 정답");
            }
            case NUMBER -> {
                require(spec.targets() == null && spec.choices() == null && hasText(spec.unit())
                        && Set.of("원", "주", "%").contains(spec.unit()), location, "NUMBER 단위 또는 형식 위반");
                require(live ? hasText(key.field()) : key.value() != null, location, "수치 정답 출처 위반");
            }
        }
    }

    private void validateTarget(Material material, Map<String, JsonNode> rows, AnswerSpec.Target target, String location) {
        if (material.source() == Material.Source.EXAMPLE) {
            JsonNode row = rows.get(target.rowId());
            require(row != null && row.has(target.field()) && !"id".equals(target.field()), location, "선택 대상 없음");
            return;
        }
        require(target.rowId().equals(material.data().symbol()), location, "선택 종목 불일치");
        try {
            BalanceField.resolve(target.field());
        } catch (IllegalArgumentException error) {
            throw new IllegalStateException(location + " 선택 잔고 항목 위반", error);
        }
    }
}
