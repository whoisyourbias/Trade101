package com.trade101.domain.tutor.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import lombok.Getter;

@Getter
@Entity
@Table(name = "learning_reports", uniqueConstraints = @UniqueConstraint(
        name = "uq_learning_reports_member", columnNames = "member_id"))
public class LearningReport {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private long memberId;
    @Column(nullable = false)
    private long lastCompletionId;
    private Long lastQuizAttemptId;
    @Column(nullable = false)
    private int formatVersion;
    @Column(nullable = false, columnDefinition = "json")
    private String evaluation;
    @Column(nullable = false, columnDefinition = "json")
    private String narrative;
    @Column(nullable = false)
    private Instant generatedAt;

    protected LearningReport() {
    }

    public LearningReport(long memberId, long lastCompletionId, Long lastQuizAttemptId, int formatVersion,
            String evaluation, String narrative, Instant generatedAt) {
        this.memberId = memberId;
        update(lastCompletionId, lastQuizAttemptId, formatVersion, evaluation, narrative, generatedAt);
    }

    public void update(long lastCompletionId, Long lastQuizAttemptId, int formatVersion,
            String evaluation, String narrative, Instant generatedAt) {
        this.lastCompletionId = lastCompletionId;
        this.lastQuizAttemptId = lastQuizAttemptId;
        this.formatVersion = formatVersion;
        this.evaluation = evaluation;
        this.narrative = narrative;
        this.generatedAt = generatedAt;
    }
}
