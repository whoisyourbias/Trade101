package com.trade101.domain.tutor.service;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.dto.LearningReportResponse;
import com.trade101.domain.tutor.entity.LearningReport;
import com.trade101.domain.tutor.evaluation.LearningEvaluator;
import com.trade101.domain.tutor.evaluation.model.LearningEvaluation;
import com.trade101.domain.tutor.gateway.LearningReportWriter;
import com.trade101.domain.tutor.report.LearningHistory;
import com.trade101.domain.tutor.report.LearningHistoryReader;
import com.trade101.domain.tutor.report.LearningReportProperties;
import com.trade101.domain.tutor.report.ReportLearningData;
import com.trade101.domain.tutor.report.ReportNarrative;
import com.trade101.domain.tutor.report.ReportNarrativeValidator;
import com.trade101.domain.tutor.report.ReportPromptBuilder;
import com.trade101.domain.tutor.report.ReportSnapshot;
import com.trade101.domain.tutor.repository.LearningReportRepository;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Service
public class LearningReportService {
    private final LearningHistoryReader learningHistoryReader;
    private final TutorContentCatalog tutorContentCatalog;
    private final ReportPromptBuilder reportPromptBuilder;
    private final LearningReportWriter learningReportWriter;
    private final ReportNarrativeValidator reportNarrativeValidator;
    private final LearningReportRepository learningReportRepository;
    private final LearningReportProperties learningReportProperties;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final TransactionTemplate saveTransaction;

    public LearningReportService(LearningHistoryReader learningHistoryReader, TutorContentCatalog tutorContentCatalog,
            ReportPromptBuilder reportPromptBuilder, LearningReportWriter learningReportWriter,
            ReportNarrativeValidator reportNarrativeValidator, LearningReportRepository learningReportRepository,
            LearningReportProperties learningReportProperties, ObjectMapper objectMapper, Clock clock,
            PlatformTransactionManager transactionManager) {
        this.learningHistoryReader = learningHistoryReader;
        this.tutorContentCatalog = tutorContentCatalog;
        this.reportPromptBuilder = reportPromptBuilder;
        this.learningReportWriter = learningReportWriter;
        this.reportNarrativeValidator = reportNarrativeValidator;
        this.learningReportRepository = learningReportRepository;
        this.learningReportProperties = learningReportProperties;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.saveTransaction = new TransactionTemplate(transactionManager);
        this.saveTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public LearningReportResponse generate(long memberId) {
        LearningHistory history = learningHistoryReader.read(memberId);
        LearningEvaluation evaluation = new LearningEvaluator().evaluate(history.evaluationInput());
        ReportSnapshot snapshot = ReportSnapshot.from(evaluation, tutorContentCatalog);
        ReportLearningData learningData = reportPromptBuilder.build(history, evaluation);
        ReportNarrative narrative = learningReportWriter.write(reportPromptBuilder.instructions(),
                reportPromptBuilder.learningDataJson(learningData), learningReportProperties.getMaxInputLength());
        ReportNarrative validated = reportNarrativeValidator.validate(narrative, learningData.hasComparableHistory());
        return save(memberId, history, snapshot, validated);
    }

    @Transactional(readOnly = true)
    public LearningReportResponse findLatest(long memberId) {
        LearningReport report = learningReportRepository.findByMemberId(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.TUTOR_REPORT_NOT_FOUND));
        return response(report);
    }

    private LearningReportResponse save(long memberId, LearningHistory history, ReportSnapshot snapshot,
            ReportNarrative narrative) {
        String evaluationJson = objectMapper.writeValueAsString(snapshot);
        String narrativeJson = objectMapper.writeValueAsString(narrative);
        return saveTransaction.execute(status -> {
            Instant generatedAt = clock.instant();
            LearningReport report = learningReportRepository.findByMemberId(memberId).orElse(null);
            if (report == null) {
                report = new LearningReport(memberId, history.lastCompletionId(), history.lastQuizAttemptId(),
                        1, evaluationJson, narrativeJson, generatedAt);
            } else {
                report.update(history.lastCompletionId(), history.lastQuizAttemptId(), 1,
                        evaluationJson, narrativeJson, generatedAt);
            }
            learningReportRepository.saveAndFlush(report);
            return LearningReportResponse.from(generatedAt, snapshot, narrative);
        });
    }

    private LearningReportResponse response(LearningReport report) {
        ReportSnapshot snapshot = objectMapper.readValue(report.getEvaluation(), ReportSnapshot.class);
        ReportNarrative narrative = objectMapper.readValue(report.getNarrative(), ReportNarrative.class);
        return LearningReportResponse.from(report.getGeneratedAt(), snapshot, narrative);
    }
}
