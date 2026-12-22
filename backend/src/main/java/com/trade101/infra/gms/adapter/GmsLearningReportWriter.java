package com.trade101.infra.gms.adapter;

import com.trade101.domain.tutor.gateway.LearningReportWriter;
import com.trade101.domain.tutor.gateway.ReportWritingFailure;
import com.trade101.domain.tutor.gateway.ReportWritingFailure.FailureType;
import com.trade101.domain.tutor.report.ReportNarrative;
import com.trade101.infra.gms.client.GmsStructuredRequest;
import com.trade101.infra.gms.client.GmsTextClient;
import com.trade101.infra.gms.error.GmsException;
import com.trade101.infra.gms.error.GmsFailureType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class GmsLearningReportWriter implements LearningReportWriter {
    private static final Logger log = LoggerFactory.getLogger(GmsLearningReportWriter.class);
    private final GmsTextClient gmsTextClient;
    private final JsonNode jsonSchema;

    public GmsLearningReportWriter(GmsTextClient gmsTextClient, ObjectMapper objectMapper) {
        this.gmsTextClient = gmsTextClient;
        this.jsonSchema = objectMapper.readTree(ReportNarrative.JSON_SCHEMA);
    }

    @Override
    public ReportNarrative write(String instructions, String learningData, int maxInputLength) {
        try {
            return gmsTextClient.generateStructured(new GmsStructuredRequest(instructions, learningData,
                    "learning_report", jsonSchema, maxInputLength), ReportNarrative.class);
        } catch (GmsException exception) {
            FailureType failureType = translate(exception.getFailureType());
            log.warn("Learning report writing failed: type={}", failureType);
            throw new ReportWritingFailure(failureType);
        }
    }

    private FailureType translate(GmsFailureType failureType) {
        return switch (failureType) {
            case CONFIGURATION_MISSING -> FailureType.CONFIGURATION_MISSING;
            case INVALID_INPUT -> FailureType.INVALID_INPUT;
            case INPUT_TOO_LONG -> FailureType.INPUT_TOO_LONG;
            case AUTHENTICATION_FAILED -> FailureType.AUTHENTICATION_FAILED;
            case RATE_LIMITED -> FailureType.RATE_LIMITED;
            case TIMEOUT -> FailureType.TIMEOUT;
            case PROVIDER_FAILURE -> FailureType.PROVIDER_FAILURE;
            case INVALID_RESPONSE -> FailureType.INVALID_RESPONSE;
        };
    }
}
