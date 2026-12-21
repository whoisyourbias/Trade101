package com.trade101.domain.tutor.evaluation;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.content.model.Question;
import com.trade101.domain.tutor.content.model.Step;
import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import com.trade101.domain.tutor.evaluation.model.EvaluationTarget;
import com.trade101.domain.tutor.evaluation.model.ItemKey;
import com.trade101.domain.tutor.evaluation.model.ItemKind;
import java.util.ArrayList;
import java.util.List;

public final class EvaluationTargetFactory {
    public List<EvaluationTarget> create(TutorContentCatalog catalog) {
        List<EvaluationTarget> targets = new ArrayList<>();
        for (Tutorial tutorial : catalog.tutorialsInOrder()) {
            for (Step step : tutorial.steps()) {
                if (step.type() != StepType.INFO) {
                    targets.add(new EvaluationTarget(new ItemKey(tutorial.id(), ItemKind.PRACTICE, step.id()),
                            step.concept(), Boolean.TRUE.equals(step.guided())));
                }
            }

            for (Question question : tutorial.quiz().questions()) {
                targets.add(new EvaluationTarget(new ItemKey(tutorial.id(), ItemKind.QUIZ, question.id()),
                        question.concept(), false));
            }
        }
        return List.copyOf(targets);
    }
}
