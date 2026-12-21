package com.trade101.domain.tutor.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.EqualsAndHashCode;
import lombok.Getter;

@Getter
@EqualsAndHashCode
@Embeddable
public class QuizAttemptAnswer {
    @Column(nullable = false, length = 50)
    private String questionId;
    @Column(nullable = false, length = 50)
    private String choiceId;
    @Column(nullable = false)
    private boolean correct;
    @Column(nullable = false, length = 50)
    private String conceptId;

    protected QuizAttemptAnswer() {
    }

    public QuizAttemptAnswer(String questionId, String choiceId, boolean correct, String conceptId) {
        this.questionId = questionId;
        this.choiceId = choiceId;
        this.correct = correct;
        this.conceptId = conceptId;
    }
}
