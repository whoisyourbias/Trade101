package com.trade101.domain.tutor.service;

import com.trade101.domain.tutor.content.TutorContentCatalog;
import com.trade101.domain.tutor.dto.LearningReportResponse;
import com.trade101.domain.tutor.entity.LearningReport;
import com.trade101.domain.tutor.evaluation.LearningEvaluator;
import com.trade101.domain.tutor.evaluation.model.LearningEvaluation;
import com.trade101.domain.tutor.gateway.LearningReportWriter;
import com.trade101.domain.tutor.gateway.ReportWritingFailure;
import com.trade101.domain.tutor.gateway.ReportWritingFailure.FailureType;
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
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

@Service
public class LearningReportService {
    private static final Logger log = LoggerFactory.getLogger(LearningReportService.class);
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
        if (history.lastCompletionId() == null) {
            throw new BusinessException(ErrorCode.TUTOR_REPORT_NOT_ELIGIBLE);
        }

        LearningReport storedReport = learningReportRepository.findByMemberId(memberId).orElse(null);
        if (storedReport != null && storedReport.getLastCompletionId() == history.lastCompletionId()
                && Objects.equals(storedReport.getLastQuizAttemptId(), history.lastQuizAttemptId())) {
            return response(storedReport);
        }

        LearningEvaluation evaluation = new LearningEvaluator().evaluate(history.evaluationInput());
        ReportSnapshot snapshot = ReportSnapshot.from(evaluation, tutorContentCatalog);
        ReportLearningData learningData = reportPromptBuilder.build(history, evaluation);
        ReportNarrative narrative = writeNarrative(learningData);
        return save(memberId, history, snapshot, narrative);
    }

    @Transactional(readOnly = true)
    public LearningReportResponse findLatest(long memberId) {
        LearningReport report = learningReportRepository.findByMemberId(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.TUTOR_REPORT_NOT_FOUND));
        return response(report);
    }

    private ReportNarrative writeNarrative(ReportLearningData learningData) {
        try {
            String instructions = reportPromptBuilder.instructions();
            String input = reportPromptBuilder.learningDataJson(learningData);
            int maxInputLength = learningReportProperties.getMaxInputLength();
            long inputLength = (long) instructions.codePointCount(0, instructions.length())
                    + input.codePointCount(0, input.length());
            if (inputLength > maxInputLength) {
                throw new ReportWritingFailure(FailureType.INPUT_TOO_LONG);
            }

            ReportNarrative narrative = learningReportWriter.write(instructions, input, maxInputLength);
            return reportNarrativeValidator.validate(narrative, learningData.hasComparableHistory());
        } catch (ReportWritingFailure exception) {
            log.warn("Learning report generation failed: type={}", exception.getFailureType());
            throw new BusinessException(ErrorCode.TUTOR_REPORT_GENERATION_FAILED);
        }
    }

    private LearningReportResponse save(long memberId, LearningHistory history, ReportSnapshot snapshot,
            ReportNarrative narrative) {
        String evaluationJson = objectMapper.writeValueAsString(snapshot);
        String narrativeJson = objectMapper.writeValueAsString(narrative);
        return saveTransaction.execute(status -> {
            // DB DATETIME(6)과 응답의 발행 시각을 같은 정밀도로 맞춘다.
            Instant generatedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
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
