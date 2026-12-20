package com.trade101.domain.tutor.service;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.model.Concept;
import com.trade101.domain.tutor.content.model.Question;
import com.trade101.domain.tutor.content.model.Quiz;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.dto.ConceptResponse;
import com.trade101.domain.tutor.dto.FinalFeedbackResponse;
import com.trade101.domain.tutor.dto.QuizAnswerRequest;
import com.trade101.domain.tutor.dto.QuizAttemptResponse;
import com.trade101.domain.tutor.dto.QuizResultResponse;
import com.trade101.domain.tutor.entity.QuizAttempt;
import com.trade101.domain.tutor.entity.QuizAttemptAnswer;
import com.trade101.domain.tutor.entity.TutorialCompletion;
import com.trade101.domain.tutor.repository.QuizAttemptRepository;
import com.trade101.domain.tutor.repository.TutorialCompletionRepository;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Clock;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TutorQuizService {
    private final TutorContentCatalog tutorContentCatalog;
    private final TutorialCompletionRepository tutorialCompletionRepository;
    private final QuizAttemptRepository quizAttemptRepository;
    private final Clock clock;

    @Autowired
    public TutorQuizService(TutorContentCatalog tutorContentCatalog,
            TutorialCompletionRepository tutorialCompletionRepository, QuizAttemptRepository quizAttemptRepository) {
        this(tutorContentCatalog, tutorialCompletionRepository, quizAttemptRepository, Clock.systemUTC());
    }

    TutorQuizService(TutorContentCatalog tutorContentCatalog,
            TutorialCompletionRepository tutorialCompletionRepository, QuizAttemptRepository quizAttemptRepository,
            Clock clock) {
        this.tutorContentCatalog = tutorContentCatalog;
        this.tutorialCompletionRepository = tutorialCompletionRepository;
        this.quizAttemptRepository = quizAttemptRepository;
        this.clock = clock;
    }

    @Transactional
    public QuizAttemptResponse submit(long memberId, long completionId, List<QuizAnswerRequest> answers) {
        TutorialCompletion completion = tutorialCompletionRepository.findByIdAndMemberId(completionId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        Tutorial tutorial = tutorContentCatalog.findTutorial(completion.getTutorialId())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        Quiz quiz = tutorial.quiz();
        Map<String, String> choicesByQuestion = validateAnswers(quiz, answers);
        if (quizAttemptRepository.existsByTutorialCompletionId(completionId)) {
            throw new BusinessException(ErrorCode.TUTOR_QUIZ_LOCKED);
        }

        List<QuizResultResponse> results = grade(quiz, choicesByQuestion);
        int score = (int) results.stream().filter(QuizResultResponse::correct).count();
        boolean passed = score >= quiz.passScore();
        Set<QuizAttemptAnswer> savedAnswers = quiz.questions().stream().map(question -> new QuizAttemptAnswer(
                question.id(), choicesByQuestion.get(question.id()),
                question.answerId().equals(choicesByQuestion.get(question.id())), question.concept()))
                .collect(Collectors.toSet());
        QuizAttempt attempt = saveAttempt(new QuizAttempt(completion, score, results.size(), passed,
                clock.instant(), savedAnswers));
        return new QuizAttemptResponse(attempt.getId(), score, results.size(), passed, results,
                finalFeedback(quiz, results, passed));
    }

    private Map<String, String> validateAnswers(Quiz quiz, List<QuizAnswerRequest> answers) {
        if (answers == null || answers.size() != quiz.questions().size()) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        Map<String, Question> questionsById = quiz.questions().stream()
                .collect(Collectors.toMap(Question::id, question -> question));
        Map<String, String> choicesByQuestion = new HashMap<>();
        for (QuizAnswerRequest answer : answers) {
            if (answer == null || answer.questionId() == null || answer.choiceId() == null) {
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            }
            Question question = questionsById.get(answer.questionId());
            if (question == null || question.choices().stream().noneMatch(choice -> choice.id().equals(answer.choiceId()))
                    || choicesByQuestion.putIfAbsent(answer.questionId(), answer.choiceId()) != null) {
                throw new BusinessException(ErrorCode.INVALID_INPUT);
            }
        }
        return choicesByQuestion;
    }

    private List<QuizResultResponse> grade(Quiz quiz, Map<String, String> choicesByQuestion) {
        return quiz.questions().stream().map(question -> {
            String choiceId = choicesByQuestion.get(question.id());
            return new QuizResultResponse(question.id(), choiceId, question.answerId().equals(choiceId),
                    question.answerId(), question.explanation());
        }).toList();
    }

    private QuizAttempt saveAttempt(QuizAttempt attempt) {
        try {
            return quizAttemptRepository.saveAndFlush(attempt);
        } catch (DataIntegrityViolationException exception) {
            throw new BusinessException(ErrorCode.TUTOR_QUIZ_LOCKED);
        }
    }

    private FinalFeedbackResponse finalFeedback(Quiz quiz, List<QuizResultResponse> results, boolean passed) {
        Set<String> reviewConceptIds = new LinkedHashSet<>();
        for (int index = 0; index < results.size(); index++) {
            if (!results.get(index).correct()) {
                reviewConceptIds.add(quiz.questions().get(index).concept());
            }
        }
        List<ConceptResponse> concepts = reviewConceptIds.stream().map(conceptId -> {
            Concept concept = tutorContentCatalog.findConcept(conceptId).orElseThrow();
            return new ConceptResponse(concept.id(), concept.name());
        }).toList();
        String message = passed ? quiz.finalFeedback().passed() : quiz.finalFeedback().failed();
        return new FinalFeedbackResponse(message, concepts, "TEMPLATE");
    }
}
