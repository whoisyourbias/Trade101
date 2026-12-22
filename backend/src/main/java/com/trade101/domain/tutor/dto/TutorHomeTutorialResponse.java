package com.trade101.domain.tutor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.AdditionalPropertiesValue;
import java.util.List;

@Schema(requiredProperties = {"id", "order", "title", "description", "concepts", "estimatedMinutes", "status"},
        additionalProperties = AdditionalPropertiesValue.FALSE)
public record TutorHomeTutorialResponse(
        @Schema(minLength = 1, maxLength = 50, description = "상세 조회에 사용하는 수업 ID") String id,
        int order,
        @Schema(minLength = 1, pattern = "\\S") String title,
        @Schema(minLength = 1, pattern = "\\S") String description,
        @Schema(description = "수업에 등록된 순서의 개념 목록") List<ConceptResponse> concepts,
        @Schema(minimum = "1", description = "예상 소요 시간(분)") int estimatedMinutes,
        @Schema(description = "회원이 한 번이라도 완료한 수업은 퀴즈 제출과 통과 여부에 관계없이 COMPLETED입니다.")
        TutorialStatus status) {
    public TutorHomeTutorialResponse {
        concepts = List.copyOf(concepts);
    }
}
