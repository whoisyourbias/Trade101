package com.trade101.domain.tutor.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "화면 표시 순서의 리포트 설명 섹션")
public record ReportSectionResponse(
        @Schema(description = "섹션 키", allowableValues = {"SUMMARY", "STRENGTHS", "IMPROVEMENTS", "GROWTH", "ADVICE"}) String key,
        @Schema(description = "서버가 정한 제목", example = "종합 평가") String title,
        @Schema(description = "줄바꿈을 보존한 리포트 문장") String body) {
}
