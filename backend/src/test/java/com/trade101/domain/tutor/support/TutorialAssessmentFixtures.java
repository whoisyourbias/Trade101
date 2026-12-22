package com.trade101.domain.tutor.support;

import com.trade101.domain.tutor.content.PracticeCatalog;
import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.TutorContentLoader;
import com.trade101.domain.tutor.content.TutorialSource;
import com.trade101.domain.tutor.content.model.AnswerSpec.Type;
import com.trade101.domain.tutor.content.model.Question;
import com.trade101.domain.tutor.content.model.Quiz;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.dto.QuizAnswerRequest;
import com.trade101.domain.tutor.sandbox.Answer;
import com.trade101.domain.tutor.sandbox.Attempt.Submission;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;

public final class TutorialAssessmentFixtures {
    private TutorialAssessmentFixtures() {
    }

    public static TutorContentCatalog catalog() {
        var lesson = PracticeCatalog.load().findTutorial("t25").orElseThrow();
        var choices = lesson.quiz().questions().get(0).choices();
        var quiz = new Quiz(2, lesson.quiz().finalFeedback(), List.of(
                new Question("q1", "order-type", "가격", choices, "a", "주문 가격"),
                new Question("q2", "order-type", "호가", choices, "b", "선행 호가"),
                new Question("q3", "order-amend-cancel", "취소", choices, "c", "미체결 수량")));
        var assessment = new Tutorial(lesson.id(), lesson.order(), lesson.title(), lesson.description(),
                lesson.concepts(), lesson.estimatedMinutes(), lesson.scenario(), lesson.steps(), quiz, lesson.area());
        return new TutorContentCatalog(new TutorContentLoader(JsonMapper.builder().build()) {
            @Override
            public List<TutorialSource> loadTutorialSources() {
                return List.of(new TutorialSource(assessment, "t25.json"));
            }
        });
    }

    public static List<Submission> correct() {
        return submissions("sell-price", "prior-bid", BigDecimal.ZERO);
    }

    public static List<Submission> wrong(String distractor) {
        return submissions("sell-qty", distractor, BigDecimal.ONE);
    }

    private static List<Submission> submissions(String target, String choice, BigDecimal quantity) {
        return List.of(new Submission("s1", new Answer(Type.SELECT, target, null, null, null)),
                new Submission("s2", new Answer(Type.CHOICE, null, choice, null, null)),
                new Submission("s3", new Answer(Type.NUMBER, null, null, quantity, "주")));
    }

    public static List<Submission> mixed() {
        var right = correct();
        var wrong = wrong("wrong-bid");
        return List.of(right.get(0), wrong.get(1), right.get(1), wrong.get(2), wrong.get(2));
    }

    public static List<QuizAnswerRequest> score(Tutorial tutorial, int score) {
        var answers = new ArrayList<QuizAnswerRequest>();
        for (var question : tutorial.quiz().questions()) {
            String choice = answers.size() < score ? question.answerId() : question.choices().stream()
                    .filter(item -> !item.id().equals(question.answerId())).findFirst().orElseThrow().id();
            answers.add(new QuizAnswerRequest(question.id(), choice));
        }
        return List.copyOf(answers);
    }
}
