package com.trade101.domain.tutor.repository;

import static org.assertj.core.api.Assertions.assertThat;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LearningReportGenerationRepositoryTest extends ReportRepositoryTestSupport {
    @Test
    @DisplayName("삽입 충돌을 거절하고 다른 소유자의 시작 시각으로 권한을 지우지 않는다")
    void tryAcquire_preservesOwner_duplicateAndWrongRelease() {
        // given
        long memberId = member();
        Instant now = Instant.parse("2026-12-22T00:00:00.123456789Z");

        // when
        boolean acquired = learningReportGenerationRepository.tryAcquire(memberId, now);
        boolean duplicate = learningReportGenerationRepository.tryAcquire(memberId, now.plusSeconds(1));
        learningReportGenerationRepository.release(memberId, now.plusSeconds(1));

        // then
        assertThat(acquired).isTrue();
        assertThat(duplicate).isFalse();
        assertThat(learningReportGenerationRepository.findStartedAt(memberId))
                .contains(now.truncatedTo(ChronoUnit.MICROS));
        learningReportGenerationRepository.release(memberId, now);
        assertThat(learningReportGenerationRepository.findStartedAt(memberId)).isEmpty();
    }

    @Test
    @DisplayName("만료 직전은 이어받지 못하고 만료된 권한의 동시 갱신 중 하나만 성공한다")
    void takeOverExpired_allowsOneWinner_concurrentRequests() throws Exception {
        // given
        long memberId = member();
        Instant old = Instant.parse("2026-12-22T00:00:00Z");
        learningReportGenerationRepository.tryAcquire(memberId, old);
        var executor = Executors.newFixedThreadPool(2);
        try {
            assertThat(learningReportGenerationRepository.takeOverExpired(memberId, old, old.plusSeconds(119)))
                    .isZero();
            var start = new java.util.concurrent.CountDownLatch(1);

            // when
            var first = executor.submit(() -> { start.await(); return learningReportGenerationRepository
                    .takeOverExpired(memberId, old, old.plusSeconds(120)); });
            var second = executor.submit(() -> { start.await(); return learningReportGenerationRepository
                    .takeOverExpired(memberId, old, old.plusSeconds(120)); });
            start.countDown();

            // then
            assertThat(first.get() + second.get()).isEqualTo(1);
            learningReportGenerationRepository.release(memberId, old);
            assertThat(learningReportGenerationRepository.findStartedAt(memberId)).contains(old.plusSeconds(120));
        } finally {
            executor.shutdownNow();
        }
    }
}
