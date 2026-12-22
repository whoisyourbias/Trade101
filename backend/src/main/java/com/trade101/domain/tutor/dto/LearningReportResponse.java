package com.trade101.domain.tutor.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.trade101.domain.tutor.report.ReportNarrative;
import com.trade101.domain.tutor.report.ReportSnapshot;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Schema(description = "발행 당시 개념 이름·평가·설명을 보존한 학습 리포트")
public record LearningReportResponse(
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        @Schema(description = "UTC ISO-8601 발행 시각. 저장본은 발행 시각을 유지한다", example = "2026-12-22T00:06:00Z") Instant generatedAt,
        @Schema(description = "모든 평가 개념 ID에 대응하는 발행 당시 이름") Map<String, String> conceptNames,
        @Schema(description = "종합 평가·강점·보완점·성장 기록·학습 조언 순서. 성장 기록이 null이면 생략") List<ReportSectionResponse> sections,
        @Schema(description = "문항 상세를 제외한 기존 학습 평가 결과") ReportSnapshot.Evaluation evaluation) {
    public LearningReportResponse {
        conceptNames = Map.copyOf(conceptNames);
        sections = List.copyOf(sections);
    }

    public static LearningReportResponse from(Instant generatedAt, ReportSnapshot snapshot, ReportNarrative narrative) {
        List<ReportSectionResponse> sections = new ArrayList<>();
        sections.add(new ReportSectionResponse("SUMMARY", "종합 평가", narrative.summary()));
        sections.add(new ReportSectionResponse("STRENGTHS", "강점", narrative.strengths()));
        sections.add(new ReportSectionResponse("IMPROVEMENTS", "보완점", narrative.improvements()));
        if (narrative.growth() != null) {
            sections.add(new ReportSectionResponse("GROWTH", "성장 기록", narrative.growth()));
        }
        sections.add(new ReportSectionResponse("ADVICE", "학습 조언", narrative.advice()));
        return new LearningReportResponse(generatedAt, snapshot.conceptNames(), sections, snapshot.evaluation());
    }
}
