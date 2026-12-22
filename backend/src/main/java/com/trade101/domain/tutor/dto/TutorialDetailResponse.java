package com.trade101.domain.tutor.dto;

import com.trade101.domain.tutor.content.model.LearningArea;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "판정 기준과 퀴즈를 제외한 튜토리얼 상세")
public record TutorialDetailResponse(
        @Schema(description = "튜토리얼 ID", example = "tutorial-1-1") String id,
        @Schema(description = "튜토리얼 제목", example = "생애 첫 주식 거래") String title,
        LearningArea area,
        @Schema(description = "가상 투자 시나리오") ScenarioResponse scenario,
        @Schema(description = "진행 순서대로 정렬된 단계") List<TutorialStepResponse> steps) {
    public TutorialDetailResponse {
        steps = List.copyOf(steps);
    }
}
