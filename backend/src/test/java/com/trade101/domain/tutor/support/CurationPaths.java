package com.trade101.domain.tutor.support;

import com.trade101.domain.tutor.content.model.ActionType;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.sandbox.Answer;
import com.trade101.domain.tutor.sandbox.Attempt;
import com.trade101.domain.tutor.sandbox.SandboxAction;
import com.trade101.domain.tutor.sandbox.TutorialAttempts;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

public final class CurationPaths {
    private CurationPaths() {
    }

    public enum Path {
        FIRST_TRY, RETRY, EXHAUSTED
    }

    public static List<Step> practices(Tutorial lesson) {
        return lesson.steps().stream().filter(step -> step.type() != StepType.INFO).toList();
    }

    public static List<Attempt> attempts(Tutorial lesson, Path path) {
        var correct = TutorialAttempts.correct(lesson);
        if (path == Path.FIRST_TRY) {
            return correct;
        }
        var steps = practices(lesson);
        var log = new ArrayList<Attempt>();
        for (int index = 0; index < steps.size(); index++) {
            var right = correct.get(index);
            var wrong = wrong(steps.get(index), right);
            log.add(wrong);
            log.add(path == Path.RETRY ? right : wrong);
        }
        return log;
    }

    public static Attempt wrong(Step step, Attempt right) {
        if (right instanceof SandboxAction) {
            return new SandboxAction(step.id(), ActionType.HOLD, null, null, null, null);
        }
        var answer = ((Attempt.Submission) right).answer();
        if (answer.value() != null) {
            return new Attempt.Submission(step.id(), new Answer(answer.type(), null, null,
                    answer.value().add(BigDecimal.ONE), answer.unit()));
        }
        return options(step).stream().filter(attempt -> !attempt.equals(right)).findFirst().orElseThrow();
    }

    public static List<Attempt.Submission> options(Step step) {
        var spec = step.answerSpec();
        return switch (spec.type()) {
            case SELECT -> spec.targets().stream().map(target -> new Attempt.Submission(step.id(),
                    new Answer(spec.type(), target.id(), null, null, null))).toList();
            case CHOICE -> spec.choices().stream().map(choice -> new Attempt.Submission(step.id(),
                    new Answer(spec.type(), null, choice.id(), null, null))).toList();
            case NUMBER -> List.of();
        };
    }
}
