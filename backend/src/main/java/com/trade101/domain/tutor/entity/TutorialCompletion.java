package com.trade101.domain.tutor.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;

@Getter
@Entity
@Table(name = "tutorial_completions")
public class TutorialCompletion {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private long memberId;
    @Column(nullable = false, length = 50)
    private String tutorialId;
    @Column(nullable = false)
    private int firstTryCorrectCount;
    @Column(nullable = false)
    private int exhaustedCount;
    @Column(nullable = false)
    private Instant completedAt;

    protected TutorialCompletion() {
    }

    public TutorialCompletion(long memberId, String tutorialId, int firstTryCorrectCount,
            int exhaustedCount, Instant completedAt) {
        this.memberId = memberId;
        this.tutorialId = tutorialId;
        this.firstTryCorrectCount = firstTryCorrectCount;
        this.exhaustedCount = exhaustedCount;
        this.completedAt = completedAt;
    }
}
