package com.trade101.domain.tutor.gateway;

import com.trade101.domain.tutor.report.ReportNarrative;

public interface LearningReportWriter {
    ReportNarrative write(String instructions, String learningData, int maxInputLength);
}
