package com.trade101.domain.tutor.evaluation.model;

/**
 * 설명 문구는 리포트 화면(frontend TutorReportEvaluation.vue)의 판정 이유 문구와 같게 유지한다.
 * AI 리포트 입력에 함께 넣어 모델이 코드 이름만 보고 뜻을 추측하지 않게 한다.
 */
public enum MasteryReason {
    NO_EVALUATION_ITEMS("평가할 문항이 아직 없어요"),
    NOT_STARTED("아직 수행한 문항이 없어요"),
    ALL_CONDITIONS_MET("숙달 조건을 모두 충족했어요"),
    PROGRESS_INCOMPLETE("아직 풀지 않은 문항이 있어요"),
    FINAL_ACCURACY_NOT_PERFECT("최종적으로 틀린 문항이 있어요"),
    INSUFFICIENT_INDEPENDENT_ITEMS("혼자 푼 평가 문항이 3개보다 적어요"),
    NO_CORRECT_QUIZ("맞힌 완료 퀴즈가 아직 없어요");

    private final String description;

    MasteryReason(String description) {
        this.description = description;
    }

    public String description() {
        return description;
    }
}
