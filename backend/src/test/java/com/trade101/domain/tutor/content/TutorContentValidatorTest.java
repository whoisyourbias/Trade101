package com.trade101.domain.tutor.content;

import static com.trade101.domain.tutor.support.TutorContentFixtures.actionStep;
import static com.trade101.domain.tutor.support.TutorContentFixtures.tutorial;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.trade101.domain.tutor.content.model.ActionType;
import com.trade101.domain.tutor.content.model.Choice;
import com.trade101.domain.tutor.content.model.Concept;
import com.trade101.domain.tutor.content.model.ExpectedAction;
import com.trade101.domain.tutor.content.model.IntRange;
import com.trade101.domain.tutor.content.model.LearningArea;
import com.trade101.domain.tutor.content.model.OrderType;
import com.trade101.domain.tutor.content.model.Question;
import com.trade101.domain.tutor.content.model.Quiz;
import com.trade101.domain.tutor.content.model.Scenario;
import com.trade101.domain.tutor.content.model.ScenarioStock;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.StepFeedback;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.sandbox.SandboxAction;
import com.trade101.domain.tutor.sandbox.StepResult;
import com.trade101.domain.tutor.sandbox.TutorialSandbox;
import com.trade101.domain.tutor.support.TutorContentFixtures;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import tools.jackson.databind.json.JsonMapper;

class TutorContentValidatorTest {
    private final TutorContentValidator tutorContentValidator = new TutorContentValidator();

    @TempDir
    Path contentDirectory;

    @Test
    @DisplayName("알 수 없는 개념 영역은 파일·개념 ID·규칙을 포함해 실패한다")
    void validate_rejectsArea_unknownCode() {
        // given
        Concept concept = new Concept("market-order", "시장가 주문", "설명", "UNKNOWN");

        // when
        // then
        assertThatThrownBy(() -> tutorContentValidator.validate(List.of(concept), List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("concepts.json/market-order 콘텐츠 규칙 위반: 알 수 없는 영역: UNKNOWN");
    }

    @Test
    @DisplayName("정의된 다섯 영역의 개념은 검증을 통과한다")
    void validate_acceptsArea_knownCodes() {
        // given
        List<Concept> concepts = Arrays.stream(LearningArea.values())
                .map(area -> new Concept(area.name(), "이름", "설명", area.name())).toList();

        // when
        // then
        assertThatCode(() -> tutorContentValidator.validate(concepts, List.of())).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("영역이 생략된 기존 개념은 null로 읽고 검증을 통과한다")
    void validate_acceptsLegacyConcept_areaOmitted() {
        // given
        Concept concept = JsonMapper.builder().build().readValue(
                "{\"id\":\"market-order\",\"name\":\"시장가 주문\",\"summary\":\"설명\"}", Concept.class);

        // when
        tutorContentValidator.validate(List.of(concept), List.of());

        // then
        assertThat(concept.area()).isNull();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidTutorials")
    @DisplayName("콘텐츠 규칙 위반 시 파일·튜토리얼 ID·규칙을 포함해 실패한다")
    void validate_rejectsContent_ruleViolated(String description, String rule, Tutorial invalid) {
        // given
        var sources = List.of(new TutorialSource(invalid, "actual-file.json"));

        // when
        // then
        assertThatThrownBy(() -> tutorContentValidator.validate(TutorContentFixtures.concepts(), sources))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("actual-file.json").hasMessageContaining("tutorial-test")
                .hasMessageContaining(rule);
    }

    @Test
    @DisplayName("실습과 개념 ID는 코드 포인트 50개까지 허용하고 초과 시 해당 단계를 표시한다")
    void validate_checksStoredIds_supplementaryCharacters() {
        // given
        String limit = "𐐀".repeat(50);
        var concepts = List.of(TutorContentFixtures.concepts().get(0),
                new Concept(limit, "항목", "설명", null), new Concept(limit + "x", "항목", "설명", null));

        // when
        // then
        assertThatCode(() -> tutorContentValidator.validate(concepts, lessonWithIds(limit, limit)))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> tutorContentValidator.validate(concepts, lessonWithIds(limit + "x", limit)))
                .hasMessageContaining("lesson.json").hasMessageContaining(limit + "x").hasMessageContaining("단계 ID");
        assertThatThrownBy(() -> tutorContentValidator.validate(concepts, lessonWithIds(limit, limit + "x")))
                .hasMessageContaining("lesson.json").hasMessageContaining(limit).hasMessageContaining("개념 ID");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "\t", "\n", "\u00a0", "\u2007", "\u202f", "\ufeff"})
    @DisplayName("실습 단계와 개념의 ID가 누락되거나 공백뿐이면 해당 파일을 알린다")
    void validate_rejectsMissingIds_blankPracticeOrConceptId(String id) {
        // given
        var sources = lessonWithIds(id, "market-order");
        var concepts = List.of(new Concept(id, "개념", "설명", null));

        // when
        // then
        assertThatThrownBy(() -> tutorContentValidator.validate(TutorContentFixtures.concepts(), sources))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("lesson.json").hasMessageContaining("단계 ID");
        assertThatThrownBy(() -> tutorContentValidator.validate(concepts, List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("concepts.json").hasMessageContaining("개념 ID");
    }

    @Test
    @DisplayName("앞뒤 공백이 있어도 실습 ID와 홈의 개념 순서 및 표시 문구를 보존한다")
    void validate_preservesContent_surroundingWhitespace() {
        // given
        String stepId = "\u00a0step ";
        String conceptId = " concept\u2007";
        var concepts = List.of(TutorContentFixtures.concepts().get(0), new Concept(conceptId, " 이름 ", "설명", null));
        var steps = lessonWithIds(stepId, conceptId).get(0).tutorial().steps();
        var lesson = tutorial().steps(steps).concepts(List.of(conceptId, "market-order"))
                .title(" 제목 ").description("\ufeff소개\u202f").build();

        // when
        tutorContentValidator.validate(concepts, List.of(new TutorialSource(lesson, "lesson.json")));

        // then
        assertThat(lesson.steps().get(0).id()).isEqualTo(stepId);
        assertThat(lesson.steps().get(0).concept()).isEqualTo(conceptId);
        assertThat(lesson.concepts()).containsExactly(conceptId, "market-order");
        assertThat(lesson.title()).isEqualTo(" 제목 ");
        assertThat(lesson.description()).isEqualTo("\ufeff소개\u202f");
        assertThat(concepts.get(1).name()).isEqualTo(" 이름 ");
    }

    private List<TutorialSource> lessonWithIds(String stepId, String conceptId) {
        var solution = new SandboxAction(stepId, ActionType.BUY, "AAA", OrderType.MARKET, 1, null);
        var step = actionStep().id(stepId).concept(conceptId).solution(solution).build();
        var lesson = tutorial().estimatedMinutes(1).steps(List.of(step)).build();
        return List.of(new TutorialSource(lesson, "lesson.json"));
    }

    @Test
    @DisplayName("홈에 표시할 개념 이름이 없거나 공백이면 어떤 개념인지 알린다")
    void validate_rejectsMissingName_referencedConcept() {
        // given
        var sources = List.of(new TutorialSource(tutorial().build(), "test.json"));

        // when
        // then
        for (String name : new String[] {null, "  ", "\t", "\u00a0", "\ufeff"}) {
            var concept = new Concept("market-order", name, "설명", null);
            assertThatThrownBy(() -> tutorContentValidator.validate(List.of(concept), sources))
                    .hasMessageContaining("market-order").hasMessageContaining("개념 이름");
        }
    }

    static Stream<Arguments> invalidTutorials() {
        return Stream.of(
                Arguments.of("제목 누락", "제목", tutorial().title(null).build()),
                Arguments.of("제목 공백", "제목", tutorial().title(" \t").build()),
                Arguments.of("소개 누락", "소개", tutorial().description(null).build()),
                Arguments.of("소개 공백", "소개", tutorial().description("\u3000").build()),
                Arguments.of("제목 공백 U+FEFF", "제목", tutorial().title("\ufeff").build()),
                Arguments.of("소개 공백 U+FEFF", "소개", tutorial().description("\ufeff").build()),
                Arguments.of("예상 시간 0", "estimatedMinutes", tutorial().estimatedMinutes(0).build()),
                Arguments.of("예상 시간 음수", "estimatedMinutes", tutorial().estimatedMinutes(-1).build()),
                Arguments.of("튜토리얼의 없는 개념", "없는 개념 참조", tutorial().concepts(List.of("missing")).build()),
                Arguments.of("단계의 없는 개념", "없는 개념 참조", tutorial().steps(List.of(actionStep().concept("missing").build())).build()),
                Arguments.of("단계 ID 중복", "단계 ID 중복", tutorial().steps(List.of(actionStep().build(), actionStep().build())).build()),
                Arguments.of("종목 ID 중복", "종목 ID 중복", tutorial().scenario(new Scenario(100_000, List.of(stock(10_000L), stock(10_000L)))).build()),
                Arguments.of("가격 길이 다름", "prices 길이 불일치", tutorial().scenario(new Scenario(100_000, List.of(stock(10_000L), new ScenarioStock("BBB", "가상종목", List.of(10_000L, 9_000L))))).build()),
                Arguments.of("빈 가격", "prices 길이는 1 이상", tutorial().scenario(new Scenario(100_000, List.of(stock()))).build()),
                Arguments.of("양수가 아닌 가격 0L", "가격은 양수", tutorial().scenario(new Scenario(100_000, List.of(stock(0L)))).build()),
                Arguments.of("양수가 아닌 가격 -1L", "가격은 양수", tutorial().scenario(new Scenario(100_000, List.of(stock(-1L)))).build()),
                Arguments.of("tick 범위 -1", "tick 범위 위반", tutorial().steps(List.of(actionStep().tick(-1).build())).build()),
                Arguments.of("tick 범위 4", "tick 범위 위반", tutorial().steps(List.of(actionStep().tick(4).build())).build()),
                Arguments.of("tick 감소", "tick 감소", tutorial().steps(List.of(actionStep().tick(2).build(), actionStep().id("s2").tick(1).build())).build()),
                Arguments.of("INFO allowedActions 금지", "INFO 판정 필드 금지", tutorial().steps(List.of(info().allowedActions(Set.of(ActionType.HOLD)).build())).build()),
                Arguments.of("INFO expected 금지", "INFO 판정 필드 금지", tutorial().steps(List.of(info().expected(List.of(new ExpectedAction(ActionType.HOLD, null, null, null, null))).build())).build()),
                Arguments.of("INFO solution 금지", "INFO 판정 필드 금지", tutorial().steps(List.of(info().solution(new SandboxAction("s1", ActionType.HOLD, null, null, null, null)).build())).build()),
                Arguments.of("INFO feedback 금지", "INFO 판정 필드 금지", tutorial().steps(List.of(info().feedback(new StepFeedback("정답", "오답", "소진")).build())).build()),
                Arguments.of("ACTION allowedActions 누락 null", "ACTION allowedActions", tutorial().steps(List.of(actionStep().allowedActions(null).build())).build()),
                Arguments.of("ACTION allowedActions 누락 Set.of()", "ACTION allowedActions", tutorial().steps(List.of(actionStep().allowedActions(Set.of()).build())).build()),
                Arguments.of("ACTION expected 누락 null", "ACTION expected", tutorial().steps(List.of(actionStep().expected(null).build())).build()),
                Arguments.of("ACTION expected 누락 List.of()", "ACTION expected", tutorial().steps(List.of(actionStep().expected(List.of()).build())).build()),
                Arguments.of("ACTION solution 누락 null", "ACTION solution", tutorial().steps(List.of(actionStep().solution(null).build())).build()),
                Arguments.of("ACTION feedback 누락 null", "ACTION feedback", tutorial().steps(List.of(actionStep().feedback(null).build())).build()),
                Arguments.of("ACTION feedback 누락 new StepFeedback(null, 오답, 소진)", "ACTION feedback", tutorial().steps(List.of(actionStep().feedback(new StepFeedback(null, "오답", "소진")).build())).build()),
                Arguments.of("ACTION feedback 누락 new StepFeedback(정답, , 소진)", "ACTION feedback", tutorial().steps(List.of(actionStep().feedback(new StepFeedback("정답", "", "소진")).build())).build()),
                Arguments.of("ACTION feedback 누락 new StepFeedback(정답, 오답,  )", "ACTION feedback", tutorial().steps(List.of(actionStep().feedback(new StepFeedback("정답", "오답", " ")).build())).build()),
                Arguments.of("expected 허용 밖", "expected 허용 행동 위반", tutorial().steps(List.of(actionStep().allowedActions(Set.of(ActionType.HOLD)).build())).build()),
                Arguments.of("solution 허용 밖", "solution 허용 행동 위반", tutorial().steps(List.of(actionStep().allowedActions(Set.of(ActionType.BUY)).solution(new SandboxAction("s1", ActionType.HOLD, null, null, null, null)).build())).build()),
                Arguments.of("expected 없는 종목", "없는 종목", tutorial().steps(List.of(actionStep().expected(List.of(new ExpectedAction(ActionType.BUY, "MISSING", null, null, null))).build())).build()),
                Arguments.of("solution 없는 종목", "없는 종목", tutorial().steps(List.of(actionStep().solution(new SandboxAction("s1", ActionType.BUY, "MISSING", OrderType.MARKET, 1, null)).build())).build()),
                Arguments.of("expected quantity 범위", "min > max", tutorial().steps(List.of(actionStep().expected(List.of(new ExpectedAction(ActionType.BUY, null, null, new IntRange(2, 1), null))).build())).build()),
                Arguments.of("expected limitPrice 범위", "min > max", tutorial().steps(List.of(actionStep().expected(List.of(new ExpectedAction(ActionType.BUY, null, null, null, new IntRange(2, 1)))).build())).build()),
                Arguments.of("solution 정답 불일치", "solution은 expected를 만족", tutorial().steps(List.of(actionStep().solution(new SandboxAction("s1", ActionType.HOLD, null, null, null, null)).build())).build()),
                Arguments.of("solution 현금 부족", "실행 가능", tutorial().steps(List.of(actionStep().expected(List.of(new ExpectedAction(ActionType.BUY, null, null, null, null))).solution(new SandboxAction("s1", ActionType.BUY, "AAA", OrderType.MARKET, 11, null)).build())).build()),
                Arguments.of("solution 보유 부족", "실행 가능", tutorial().steps(List.of(actionStep().expected(List.of(new ExpectedAction(ActionType.SELL, null, null, null, null))).solution(new SandboxAction("s1", ActionType.SELL, "AAA", OrderType.MARKET, 1, null)).build())).build()),
                Arguments.of("solution 잘못된 단계 ID", "모범 행동 경로 위반", tutorial().steps(List.of(actionStep().solution(new SandboxAction("missing", ActionType.BUY, "AAA", OrderType.MARKET, 1, null)).build())).build()),
                Arguments.of("solution 필수 주문 필드 누락", "모범 행동 경로 위반", tutorial().steps(List.of(actionStep().solution(new SandboxAction("s1", ActionType.BUY, "AAA", null, 1, null)).build())).build()),
                Arguments.of("문항 ID 중복", "문항 ID 중복", tutorial().quiz(quiz(1, question(), question())).build()),
                Arguments.of("문항 없는 개념", "없는 개념 참조", tutorial().quiz(quiz(1, new Question("q1", "missing", "질문", question().choices(), "a", "해설"))).build()),
                Arguments.of("보기 수 부족", "보기는 정확히 4개", tutorial().quiz(quiz(1, new Question("q1", "market-order", "질문", question().choices().subList(0, 3), "a", "해설"))).build()),
                Arguments.of("보기 ID 중복", "보기 ID 중복", tutorial().quiz(quiz(1, new Question("q1", "market-order", "질문", List.of(new Choice("a", "1"), new Choice("a", "2"), new Choice("c", "3"), new Choice("d", "4")), "a", "해설"))).build()),
                Arguments.of("없는 정답 보기", "answerId", tutorial().quiz(quiz(1, new Question("q1", "market-order", "질문", question().choices(), "missing", "해설"))).build()),
                Arguments.of("passScore 0", "passScore 범위 위반", tutorial().quiz(quiz(0, question())).build()),
                Arguments.of("passScore 2", "passScore 범위 위반", tutorial().quiz(quiz(2, question())).build()));
    }

    @Test
    @DisplayName("모범 경로 앞 단계의 예약 현금을 빼면 다음 모범 주문을 거절한다")
    void validate_rejectsSolutionPath_cashReservedByEarlierStep() {
        // given
        var first = actionStep().expected(List.of(new ExpectedAction(ActionType.BUY, null, null, null, null)))
                .solution(new SandboxAction("s1", ActionType.BUY, "AAA", OrderType.LIMIT, 10, 9_000L)).build();
        var second = actionStep().id("s2")
                .expected(List.of(new ExpectedAction(ActionType.BUY, null, null, null, null)))
                .solution(new SandboxAction("s2", ActionType.BUY, "AAA", OrderType.MARKET, 2, null)).build();
        var invalid = tutorial().steps(List.of(first, second)).build();

        // when
        // then
        assertThatThrownBy(() -> tutorContentValidator.validate(TutorContentFixtures.concepts(),
                List.of(new TutorialSource(invalid, "reserved.json"))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("reserved.json")
                .hasMessageContaining("s2").hasMessageContaining("REJECTED");
    }

    @Test
    @DisplayName("선택 필드 생략과 여러 기대 행동을 허용하고 ID는 각 부모 범위에서 고유하다")
    void validate_acceptsSolutionPath_optionalExpectedFieldsAndScopedIds() {
        // given
        var valid = tutorial().steps(List.of(actionStep().expected(List.of(
                new ExpectedAction(ActionType.HOLD, null, null, null, null),
                new ExpectedAction(ActionType.BUY, null, null, new IntRange(1, 1), null))).build())).build();
        var second = tutorial().id("second").order(2).steps(valid.steps()).build();
        var sources = List.of(new TutorialSource(valid, "first.json"),
                new TutorialSource(second, "second.json"));

        // when
        // then
        assertThatCode(() -> tutorContentValidator.validate(TutorContentFixtures.concepts(), sources))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("개념 ID 중복은 개념 파일과 ID를 포함해 실패한다")
    void validate_rejectsConcepts_duplicateId() {
        // given
        Concept concept = TutorContentFixtures.concepts().get(0);

        // when
        // then
        assertThatThrownBy(() -> tutorContentValidator.validate(List.of(concept, concept), List.of()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("concepts.json")
                .hasMessageContaining("market-order").hasMessageContaining("개념 ID 중복");
    }

    @Test
    @DisplayName("튜토리얼 ID와 순서 중복은 파일과 ID를 포함해 실패한다")
    void validate_rejectsTutorials_duplicateIdOrOrder() {
        // given
        var first = new TutorialSource(tutorial().build(), "first.json");
        var duplicateId = new TutorialSource(tutorial().order(2).build(), "second.json");
        var duplicateOrder = new TutorialSource(tutorial().id("second").build(), "second.json");

        // when
        // then
        assertThatThrownBy(() -> tutorContentValidator.validate(TutorContentFixtures.concepts(), List.of(first, duplicateId)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("second.json")
                .hasMessageContaining("tutorial-test").hasMessageContaining("튜토리얼 ID 중복");
        assertThatThrownBy(() -> tutorContentValidator.validate(TutorContentFixtures.concepts(), List.of(first, duplicateOrder)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("second.json")
                .hasMessageContaining("second").hasMessageContaining("order 중복");
    }

    @Test
    @DisplayName("잘못된 콘텐츠가 있으면 Spring 컨텍스트 초기화에 실패한다")
    void createCatalog_failsContextInitialization_invalidContent() throws Exception {
        // given
        JsonMapper objectMapper = JsonMapper.builder().build();
        Files.createDirectories(contentDirectory.resolve("tutorials"));
        Files.writeString(contentDirectory.resolve("concepts.json"), objectMapper.writeValueAsString(TutorContentFixtures.concepts()));
        Files.writeString(contentDirectory.resolve("tutorials/wrong-name.json"), objectMapper.writeValueAsString(
                tutorial().steps(List.of(actionStep().tick(-1).build())).build()));
        TutorContentLoader tutorContentLoader = new TutorContentLoader(objectMapper, contentDirectory.toUri().toString());
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(TutorContentLoader.class, () -> tutorContentLoader);
            context.registerBean(TutorContentCatalog.class);

            // when
            // then
            assertThatThrownBy(context::refresh).hasRootCauseInstanceOf(IllegalStateException.class)
                    .hasStackTraceContaining("wrong-name.json [tutorial-test]/s1")
                    .hasStackTraceContaining("tick 범위 위반");
        }
    }

    @Test
    @DisplayName("실제 classpath 콘텐츠 전체가 검증을 통과한다")
    void validate_acceptsAllContent_classpathResourcesPresent() {
        // given
        TutorContentLoader tutorContentLoader = new TutorContentLoader(JsonMapper.builder().build());

        // when
        TutorContentCatalog tutorContentCatalog = new TutorContentCatalog(tutorContentLoader);
        List<Tutorial> legacyTutorials = tutorContentCatalog.tutorialsInOrder().stream()
                .filter(tutorial -> List.of("tutorial-01", "tutorial-02", "tutorial-03").contains(tutorial.id()))
                .toList();

        // then
        assertThat(legacyTutorials).extracting(Tutorial::id)
                .containsExactly("tutorial-01", "tutorial-02", "tutorial-03");
        assertThat(legacyTutorials).allSatisfy(tutorial -> {
            assertThat(tutorial.quiz().questions()).hasSize(3);
            assertThat(tutorial.quiz().passScore()).isEqualTo(2);
        });
    }

    @Test
    @DisplayName("매도 콘텐츠의 상승 구간은 수익을 실현하고 하락 구간은 손실을 확정한다")
    void replay_realizesProfitAndLoss_packagedSellTutorial() {
        // given
        Tutorial tutorial = packagedTutorial("tutorial-02");
        var actions = tutorial.steps().stream().filter(step -> step.type() == StepType.ACTION)
                .map(Step::solution).toList();
        TutorialSandbox tutorialSandbox = new TutorialSandbox();

        // when
        var bought = tutorialSandbox.replay(tutorial, actions.subList(0, 1)).portfolio();
        var tookProfit = tutorialSandbox.replay(tutorial, actions.subList(0, 2)).portfolio();
        var stoppedLoss = tutorialSandbox.replay(tutorial, actions).portfolio();

        // then
        assertThat(bought.cash()).isEqualTo(60_000);
        assertThat(bought.holdings().get(0).quantity()).isEqualTo(4);
        assertThat(tookProfit.cash()).isEqualTo(84_000);
        assertThat(tookProfit.holdings().get(0).quantity()).isEqualTo(2);
        assertThat(stoppedLoss.cash()).isEqualTo(100_000);
        assertThat(stoppedLoss.holdings()).isEmpty();
        assertThat(tookProfit.realizedPnl().won()).isEqualTo(4000);
        assertThat(stoppedLoss.realizedPnl().won()).isZero();
    }

    @Test
    @DisplayName("지정가 콘텐츠는 예약 현금을 유지하다 이후 tick에 체결하고 차액을 돌려준다")
    void replay_fillsLaterAndReturnsDifference_packagedLimitTutorial() {
        // given
        Tutorial tutorial = packagedTutorial("tutorial-03");
        var actions = tutorial.steps().stream().filter(step -> step.type() == StepType.ACTION)
                .map(Step::solution).toList();
        TutorialSandbox tutorialSandbox = new TutorialSandbox();
        Step fillStep = tutorial.steps().stream().filter(step -> step.id().equals("s5")).findFirst().orElseThrow();

        // when
        var ordered = tutorialSandbox.replay(tutorial, actions.subList(0, 1)).portfolio();
        var waiting = tutorialSandbox.replay(tutorial, actions.subList(0, 2)).portfolio();
        var filled = tutorialSandbox.portfolioAt(tutorial, actions.subList(0, 2), fillStep);

        // then
        assertThat(ordered.tick()).isZero();
        assertThat(ordered.cash()).isEqualTo(100_000);
        assertThat(ordered.reservedCash()).isEqualTo(47_500);
        assertThat(ordered.pendingOrders()).hasSize(1);
        assertThat(waiting.tick()).isEqualTo(1);
        assertThat(waiting.reservedCash()).isEqualTo(47_500);
        assertThat(waiting.pendingOrders()).hasSize(1);
        assertThat(filled.tick()).isEqualTo(2);
        assertThat(filled.cash()).isEqualTo(53_000);
        assertThat(filled.reservedCash()).isZero();
        assertThat(filled.pendingOrders()).isEmpty();
        assertThat(filled.holdings().get(0).quantity()).isEqualTo(5);
        assertThat(filled.cash() - (waiting.cash() - waiting.reservedCash())).isEqualTo(500);
    }

    @ParameterizedTest(name = "{0} / {1}")
    @CsvSource({
            "tutorial-01, CORRECT,   1000000, 950000,     0, 919400, 8, 1",
            "tutorial-01, EXHAUSTED, 1000000, 950000,     0, 919400, 8, 1",
            "tutorial-02, CORRECT,    100000,  60000,     0, 100000, 0, 2",
            "tutorial-02, EXHAUSTED,  100000,  60000,     0, 100000, 0, 2",
            "tutorial-03, CORRECT,    100000, 100000, 47500,  53000, 5, 2",
            "tutorial-03, EXHAUSTED,  100000, 100000, 47500,  53000, 5, 2"
    })
    @DisplayName("기존 수업에서 첫 오답 뒤 재시도 정답과 기회 소진은 첫 주문을 한 번만 반영하고 수업을 완료한다")
    void replay_completesOnce_packagedTutorialRetry(String id, StepResult secondResult, long initialCash,
            long orderedCash, long reservedCash, long finalCash, int quantity, int remainingSteps) {
        // given
        Tutorial tutorial = packagedTutorial(id);
        TutorialSandbox sandbox = new TutorialSandbox();
        List<SandboxAction> solutions = tutorial.steps().stream().filter(step -> step.type() == StepType.ACTION)
                .map(Step::solution).toList();
        SandboxAction hold = new SandboxAction("s2", ActionType.HOLD, null, null, null, null);
        boolean exhausted = secondResult == StepResult.EXHAUSTED;
        List<SandboxAction> history = new ArrayList<>();
        history.add(hold);
        history.add(exhausted ? hold : solutions.get(0));
        history.addAll(solutions.subList(1, solutions.size()));

        // when
        var first = sandbox.replay(tutorial, history.subList(0, 1));
        var retry = sandbox.replay(tutorial, history.subList(0, 2));
        var completed = sandbox.replay(tutorial, history);

        // then
        assertThat(first.allPracticesFinished()).isFalse();
        assertThat(first.outcomes()).singleElement().satisfies(outcome -> {
            assertThat(outcome.result()).isEqualTo(StepResult.INCORRECT);
            assertThat(outcome.attempt()).isEqualTo(1);
            assertThat(outcome.appliedSolution()).isNull();
        });
        assertThat(first.portfolio().cash()).isEqualTo(initialCash);
        assertThat(first.portfolio().reservedCash()).isZero();
        assertThat(first.portfolio().pendingOrders()).isEmpty();
        assertThat(first.portfolio().holdings()).isEmpty();
        assertThat(retry.allPracticesFinished()).isFalse();
        var second = retry.outcomes().get(1);
        assertThat(second.attempt()).isEqualTo(2);
        assertThat(second.result()).isEqualTo(secondResult);
        assertThat(second.appliedSolution()).isEqualTo(exhausted ? solutions.get(0) : null);
        assertThat(retry.portfolio().cash()).isEqualTo(orderedCash);
        assertThat(retry.portfolio().reservedCash()).isEqualTo(reservedCash);
        assertThat(retry.portfolio().pendingOrders()).hasSize(reservedCash == 0 ? 0 : 1);
        assertThat(completed.allPracticesFinished()).isTrue();
        assertThat(completed.firstTryCorrectCount()).isEqualTo(remainingSteps);
        assertThat(completed.exhaustedCount()).isEqualTo(exhausted ? 1 : 0);
        assertThat(completed.portfolio().cash()).isEqualTo(finalCash);
        assertThat(completed.portfolio().reservedCash()).isZero();
        assertThat(completed.portfolio().pendingOrders()).isEmpty();
        if (quantity == 0) {
            assertThat(completed.portfolio().holdings()).isEmpty();
        } else {
            assertThat(completed.portfolio().holdings()).singleElement().satisfies(holding -> {
                assertThat(holding.quantity()).isEqualTo(quantity);
                assertThat(holding.reservedQuantity()).isZero();
            });
        }
    }

    private Tutorial packagedTutorial(String id) {
        return new TutorContentCatalog(new TutorContentLoader(JsonMapper.builder().build()))
                .findTutorial(id).orElseThrow();
    }

    private static TutorContentFixtures.StepBuilder info() {
        return actionStep().type(StepType.INFO).allowedActions(null).expected(null).solution(null).feedback(null);
    }

    private static ScenarioStock stock(Long... prices) {
        return new ScenarioStock("AAA", "가상전자", List.of(prices));
    }

    private static Question question() {
        return tutorial().build().quiz().questions().get(0);
    }

    private static Quiz quiz(int passScore, Question... questions) {
        return new Quiz(passScore, tutorial().build().quiz().finalFeedback(), List.of(questions));
    }

    @Test
    @DisplayName("열 자료의 모범 답변을 재생하면 월요일 휴무 여부에 따라 결제일이 달라진다")
    void validate_acceptsAllMaterials_twoCalendars() {
        // given
        var tutorial = PracticeCatalog.load().findTutorial("materials").orElseThrow();

        // when
        var result = new TutorialSandbox().replaySolutions(tutorial);

        // then
        assertThat(result.firstTryCorrectCount()).isEqualTo(11);
        assertThat(tutorial.steps().stream().map(step -> step.material().kind()).distinct()).hasSize(10);
        assertThat(tutorial.steps()).filteredOn(step -> step.id().equals("open") || step.id().equals("closed"))
                .extracting(step -> step.expectedAnswer().targetId()).containsExactly("22", "23");
    }
}
