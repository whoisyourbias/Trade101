package com.trade101.domain.tutor.evaluation.model;

public record EvaluationTarget(ItemKey itemKey, String conceptId, boolean guided) {
    public EvaluationTarget {
        if (itemKey.kind() == ItemKind.QUIZ && guided) {
            throw new IllegalArgumentException("퀴즈는 따라 하기 문항일 수 없습니다: " + itemKey);
        }
    }
}
