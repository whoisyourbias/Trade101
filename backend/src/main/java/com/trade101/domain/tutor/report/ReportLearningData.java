package com.trade101.domain.tutor.report;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.trade101.domain.tutor.evaluation.model.ItemKind;
import com.trade101.domain.tutor.evaluation.model.MasteryReason;
import com.trade101.domain.tutor.evaluation.model.MasteryStatus;
import java.util.List;

public record ReportLearningData(List<ConceptData> concepts, List<String> notStartedConcepts,
                                 boolean hasComparableHistory) {
    public ReportLearningData {
        concepts = List.copyOf(concepts);
        notStartedConcepts = List.copyOf(notStartedConcepts);
    }

    public record ConceptData(String name, String summary, MasteryStatus status, List<MasteryReason> reasons,
                              List<String> reasonDescriptions,
                              @JsonInclude(JsonInclude.Include.NON_NULL) Boolean allPracticeFirstTry,
                              String firstTryAccuracy, String retrySuccessRate, List<ItemData> items) {
        public ConceptData {
            reasons = List.copyOf(reasons);
            reasonDescriptions = List.copyOf(reasonDescriptions);
            items = List.copyOf(items);
        }
    }

    /**
     * latest·change·submission은 history에서 코드가 미리 계산한 값이다.
     * 모델이 배열을 해석하다 최신 결과나 변화 방향을 잘못 읽지 않게 한다.
     */
    public record ItemData(ItemKind kind, String tutorial, String text, int attempts,
                           @JsonInclude(JsonInclude.Include.NON_NULL) QuizSubmission submission,
                           @JsonInclude(JsonInclude.Include.NON_NULL) String latest,
                           @JsonInclude(JsonInclude.Include.NON_NULL) ItemChange change,
                           List<?> history,
                           @JsonInclude(JsonInclude.Include.NON_NULL) String explanation) {
        public ItemData {
            history = List.copyOf(history);
        }
    }

    /** 직전 회차 결과와 최신 회차 결과를 비교한 방향이다. 비교할 결과가 없으면 쓰지 않는다. */
    public enum ItemChange {
        IMPROVED,
        WORSENED,
        UNCHANGED
    }

    public enum QuizSubmission {
        SUBMITTED,
        NOT_SUBMITTED_LATEST,
        NEVER_SUBMITTED
    }

    public record QuizResult(String result,
                             @JsonInclude(JsonInclude.Include.NON_NULL) String chosen) {
    }
}
