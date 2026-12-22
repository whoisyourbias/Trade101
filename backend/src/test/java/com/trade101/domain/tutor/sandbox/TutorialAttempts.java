package com.trade101.domain.tutor.sandbox;

import com.trade101.domain.tutor.content.model.StepType;
import com.trade101.domain.tutor.content.model.Tutorial;
import java.util.ArrayList;
import java.util.List;

public final class TutorialAttempts {
    private TutorialAttempts() {
    }

    public static List<Attempt> correct(Tutorial tutorial) {
        var history = new ArrayList<Attempt>();
        var sandbox = new TutorialSandbox();
        var evaluator = new AnswerEvaluator();
        for (var step : tutorial.steps()) {
            if (step.type() == StepType.ACTION) {
                history.add(step.solution());
            } else if (step.type() == StepType.ANSWER) {
                var entry = sandbox.portfolioAt(tutorial, history, step);
                var valuation = PortfolioValuation.evaluate(tutorial.scenario(), entry);
                history.add(new Attempt.Submission(step.id(), evaluator.expected(step, valuation)));
            }
        }
        return List.copyOf(history);
    }
}
