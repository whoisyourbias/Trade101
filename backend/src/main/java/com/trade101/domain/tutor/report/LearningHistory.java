package com.trade101.domain.tutor.report;

import com.trade101.domain.tutor.evaluation.model.EvaluationInput;
import com.trade101.domain.tutor.evaluation.model.ItemKey;
import com.trade101.domain.tutor.evaluation.model.ItemOutcome;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public record LearningHistory(EvaluationInput evaluationInput, Map<ItemKey, List<Judgement>> judgements,
                              Map<String, Long> latestCompletionIds, Set<Long> submittedCompletionIds,
                              Long lastCompletionId, Long lastQuizAttemptId) {
    public LearningHistory {
        Map<ItemKey, List<Judgement>> copied = new LinkedHashMap<>();
        judgements.forEach((key, values) -> copied.put(key, List.copyOf(values)));
        judgements = Map.copyOf(copied);
        latestCompletionIds = Map.copyOf(latestCompletionIds);
        submittedCompletionIds = Set.copyOf(submittedCompletionIds);
    }

    public boolean latestRunNotSubmitted(String tutorialId) {
        Long completionId = latestCompletionIds.get(tutorialId);
        return completionId != null && !submittedCompletionIds.contains(completionId);
    }

    public record Judgement(ItemOutcome outcome, String choiceId) {
    }
}
