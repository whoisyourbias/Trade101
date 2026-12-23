package com.trade101.domain.tutor.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

@Testcontainers
@DirtiesContext
@DataJpaTest(showSql = false)
@Import({LearningReportGenerationRepository.class, TutorialStepResultRepository.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
abstract class ReportRepositoryTestSupport {
    @Container
    @ServiceConnection
    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4");
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired LearningReportRepository learningReportRepository;
    @Autowired LearningReportGenerationRepository learningReportGenerationRepository;
    @Autowired TutorialStepResultRepository tutorialStepResultRepository;
    @Autowired TutorialCompletionRepository tutorialCompletionRepository;
    @Autowired QuizAttemptRepository quizAttemptRepository;

    long member() {
        String email = UUID.randomUUID() + "@test.example";
        jdbcTemplate.update("INSERT INTO members (email_delivery, email_lookup) VALUES (?, ?)", email, email);
        return jdbcTemplate.queryForObject("SELECT id FROM members WHERE email_lookup = ?", Long.class, email);
    }

    long complete(long memberId, Instant completedAt) {
        return tutorialCompletionRepository.saveAndFlush(new com.trade101.domain.tutor.entity.TutorialCompletion(
                memberId, "tutorial-04", 1, 0, completedAt)).getId();
    }
}
