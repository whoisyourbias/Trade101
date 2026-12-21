package com.trade101.domain.tutor.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.UniqueConstraint;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

@Getter
@Entity
@Table(name = "quiz_attempts", uniqueConstraints = @UniqueConstraint(
        name = "uq_quiz_attempts_tutorial_completion_id", columnNames = "tutorial_completion_id"))
public class QuizAttempt {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private long tutorialCompletionId;
    @Column(nullable = false)
    private long memberId;
    @Column(nullable = false, length = 50)
    private String tutorialId;
    @Column(nullable = false)
    private int score;
    @Column(nullable = false)
    private int questionCount;
    @Column(nullable = false)
    private boolean passed;
    @Column(nullable = false)
    private Instant submittedAt;
    @ElementCollection
    @CollectionTable(name = "quiz_attempt_answers", joinColumns = @JoinColumn(name = "quiz_attempt_id"))
    private Set<QuizAttemptAnswer> answers = new HashSet<>();

    protected QuizAttempt() {
    }

    public QuizAttempt(TutorialCompletion completion, int score, int questionCount, boolean passed,
            Instant submittedAt, Set<QuizAttemptAnswer> answers) {
        this.tutorialCompletionId = completion.getId();
        this.memberId = completion.getMemberId();
        this.tutorialId = completion.getTutorialId();
        this.score = score;
        this.questionCount = questionCount;
        this.passed = passed;
        this.submittedAt = submittedAt;
        this.answers = new HashSet<>(answers);
    }

    public Set<QuizAttemptAnswer> getAnswers() {
        return Collections.unmodifiableSet(answers);
    }
}
