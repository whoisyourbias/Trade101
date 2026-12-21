package com.trade101.domain.tutor.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.model.Choice;
import com.trade101.domain.tutor.content.model.Concept;
import com.trade101.domain.tutor.content.model.Question;
import com.trade101.domain.tutor.content.model.Quiz;
import com.trade101.domain.tutor.content.model.QuizFinalFeedback;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.dto.QuizAnswerRequest;
import com.trade101.domain.tutor.entity.QuizAttempt;
import com.trade101.domain.tutor.entity.TutorialCompletion;
import com.trade101.domain.tutor.repository.QuizAttemptRepository;
import com.trade101.domain.tutor.repository.TutorialCompletionRepository;
import com.trade101.domain.tutor.support.TutorContentFixtures;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;

class TutorQuizServiceTest {
    private final TutorContentCatalog tutorContentCatalog = mock(TutorContentCatalog.class);
    private final TutorialCompletionRepository tutorialCompletionRepository = mock(TutorialCompletionRepository.class);
    private final QuizAttemptRepository quizAttemptRepository = mock(QuizAttemptRepository.class);
    private final Instant now = Instant.parse("2026-12-20T01:02:03Z");
    private final TutorQuizService tutorQuizService = new TutorQuizService(tutorContentCatalog,
            tutorialCompletionRepository, quizAttemptRepository, Clock.fixed(now, ZoneOffset.UTC));
    private final Tutorial tutorial = TutorContentFixtures.tutorial().quiz(new Quiz(2,
            new QuizFinalFeedback("통과", "복습"), List.of(
                    question("q1", "limit-order"), question("q2", "market-order"),
                    question("q3", "limit-order"), question("q4", "market-order")))).build();

    @BeforeEach
    void setUp() {
        TutorialCompletion completion = mock(TutorialCompletion.class);
        when(completion.getId()).thenReturn(12L);
        when(completion.getMemberId()).thenReturn(7L);
        when(completion.getTutorialId()).thenReturn(tutorial.id());
        when(tutorialCompletionRepository.findByIdAndMemberId(12, 7)).thenReturn(Optional.of(completion));
        when(tutorContentCatalog.findTutorial(tutorial.id())).thenReturn(Optional.of(tutorial));
        when(tutorContentCatalog.findConcept("market-order"))
                .thenReturn(Optional.of(new Concept("market-order", "시장가 주문", "", null)));
        when(tutorContentCatalog.findConcept("limit-order"))
                .thenReturn(Optional.of(new Concept("limit-order", "지정가 주문", "", null)));
        when(quizAttemptRepository.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    @DisplayName("통과 점수와 같은 점수는 통과하며 콘텐츠 순서로 채점하고 고정 시각과 개념을 저장한다")
    void submit_passesAndSaves_scoreEqualsPassScore() {
        // given
        var answers = List.of(answer("q4", "a"), answer("q3", "b"), answer("q2", "a"), answer("q1", "b"));

        // when
        var result = tutorQuizService.submit(7, 12, answers);

        // then
        assertThat(result.score()).isEqualTo(2);
        assertThat(result.questionCount()).isEqualTo(4);
        assertThat(result.passed()).isTrue();
        assertThat(result.results()).extracting("questionId").containsExactly("q1", "q2", "q3", "q4");
        assertThat(result.results().get(0).choiceId()).isEqualTo("b");
        assertThat(result.results().get(0).correct()).isFalse();
        assertThat(result.results().get(0).answerId()).isEqualTo("a");
        assertThat(result.results().get(0).explanation()).isEqualTo("해설");
        assertThat(result.finalFeedback().message()).isEqualTo("통과");
        assertThat(result.finalFeedback().source()).isEqualTo("TEMPLATE");
        assertThat(result.finalFeedback().reviewConcepts()).extracting("id").containsExactly("limit-order");
        var saved = ArgumentCaptor.forClass(QuizAttempt.class);
        verify(quizAttemptRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getSubmittedAt()).isEqualTo(now);
        assertThat(saved.getValue().getTutorialCompletionId()).isEqualTo(12);
        assertThat(saved.getValue().getMemberId()).isEqualTo(7);
        assertThat(saved.getValue().getTutorialId()).isEqualTo(tutorial.id());
        assertThat(saved.getValue().getScore()).isEqualTo(2);
        assertThat(saved.getValue().getQuestionCount()).isEqualTo(4);
        assertThat(saved.getValue().isPassed()).isTrue();
        assertThat(saved.getValue().getAnswers()).extracting("conceptId")
                .containsExactlyInAnyOrder("limit-order", "market-order", "limit-order", "market-order");
    }

    @Test
    @DisplayName("통과 점수 미만이면 실패 문구와 문항 순서상 중복 없는 복습 개념을 반환한다")
    void submit_returnsFailedFeedback_scoreBelowPassScore() {
        // given
        var answers = List.of(answer("q4", "b"), answer("q3", "b"), answer("q2", "b"), answer("q1", "b"));

        // when
        var result = tutorQuizService.submit(7, 12, answers);

        // then
        assertThat(result.score()).isZero();
        assertThat(result.passed()).isFalse();
        assertThat(result.finalFeedback().message()).isEqualTo("복습");
        assertThat(result.finalFeedback().reviewConcepts()).extracting("id").containsExactly("limit-order", "market-order");
        assertThat(result.finalFeedback().reviewConcepts()).extracting("name").containsExactly("지정가 주문", "시장가 주문");
    }

    @Test
    @DisplayName("모든 문항을 맞히면 복습 개념이 없다")
    void submit_returnsEmptyReviewConcepts_allCorrect() {
        // given
        var answers = correctAnswers();

        // when
        var result = tutorQuizService.submit(7, 12, answers);

        // then
        assertThat(result.score()).isEqualTo(4);
        assertThat(result.passed()).isTrue();
        assertThat(result.finalFeedback().reviewConcepts()).isEmpty();
    }

    @Test
    @DisplayName("누락·중복·없는 문항과 보기·null 답안은 입력 오류이며 시도를 저장하지 않는다")
    void submit_throwsInvalidInput_invalidAnswers() {
        // given
        List<List<QuizAnswerRequest>> invalid = Arrays.asList(null, List.of(), Arrays.asList((QuizAnswerRequest) null),
                List.of(answer("q1", "a")),
                List.of(answer("q1", "a"), answer("q1", "a"), answer("q3", "a"), answer("q4", "a")),
                List.of(answer("missing", "a"), answer("q2", "a"), answer("q3", "a"), answer("q4", "a")),
                List.of(answer("q1", "missing"), answer("q2", "a"), answer("q3", "a"), answer("q4", "a")),
                List.of(answer(null, "a"), answer("q2", "a"), answer("q3", "a"), answer("q4", "a")),
                List.of(answer("q1", null), answer("q2", "a"), answer("q3", "a"), answer("q4", "a")));

        // when
        // then
        for (var answers : invalid) {
            assertError(() -> tutorQuizService.submit(7, 12, answers), ErrorCode.INVALID_INPUT);
        }
        verifyNoInteractions(quizAttemptRepository);
    }

    @Test
    @DisplayName("없는 완료와 다른 회원의 완료는 모두 NOT_FOUND이며 이력을 확인하거나 저장하지 않는다")
    void submit_throwsNotFound_missingOrOtherMembersCompletion() {
        // given
        when(tutorialCompletionRepository.findByIdAndMemberId(12, 8)).thenReturn(Optional.empty());
        when(tutorialCompletionRepository.findByIdAndMemberId(99, 7)).thenReturn(Optional.empty());

        // when
        // then
        assertError(() -> tutorQuizService.submit(8, 12, correctAnswers()), ErrorCode.NOT_FOUND);
        assertError(() -> tutorQuizService.submit(7, 99, correctAnswers()), ErrorCode.NOT_FOUND);
        verifyNoInteractions(quizAttemptRepository);
    }

    @Test
    @DisplayName("이미 제출한 완료와 동시 제출의 고유 제약 충돌은 퀴즈 잠김 오류다")
    void submit_throwsQuizLocked_existingAttemptOrConcurrentInsert() {
        // given
        when(quizAttemptRepository.existsByTutorialCompletionId(12)).thenReturn(true, false);
        when(quizAttemptRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate"));

        // when
        // then
        assertError(() -> tutorQuizService.submit(7, 12, correctAnswers()), ErrorCode.TUTOR_QUIZ_LOCKED);
        assertError(() -> tutorQuizService.submit(7, 12, correctAnswers()), ErrorCode.TUTOR_QUIZ_LOCKED);
    }

    private List<QuizAnswerRequest> correctAnswers() {
        return List.of(answer("q1", "a"), answer("q2", "a"), answer("q3", "a"), answer("q4", "a"));
    }

    private QuizAnswerRequest answer(String question, String choice) {
        return new QuizAnswerRequest(question, choice);
    }

    private static Question question(String id, String concept) {
        return new Question(id, concept, "질문", List.of(new Choice("a", "정답"), new Choice("b", "오답"),
                new Choice("c", "오답"), new Choice("d", "오답")), "a", "해설");
    }

    private void assertError(Runnable operation, ErrorCode code) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(BusinessException.class,
                exception -> assertThat(exception.getErrorCode()).isEqualTo(code));
    }
}
