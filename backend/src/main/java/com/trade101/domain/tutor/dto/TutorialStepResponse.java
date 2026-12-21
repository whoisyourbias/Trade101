package com.trade101.domain.tutor.dto;

import com.trade101.domain.tutor.content.model.Material;
import com.trade101.domain.tutor.content.model.AnswerSpec;

import com.trade101.domain.tutor.content.model.ActionType;
import com.trade101.domain.tutor.content.model.StepType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Set;

@Schema(description = "튜토리얼 단계의 공개 안내")
public record TutorialStepResponse(
        @Schema(description = "단계 ID", example = "s2") String id,
        @Schema(description = "안내 또는 실습 단계") StepType type,
        @Schema(description = "단계의 가격 시점", example = "0") int tick,
        @Schema(description = "개념 ID", example = "market-order") String concept,
        @Schema(description = "단계 안내 문구") String instruction,
        @Schema(description = "실습에서 허용하는 행동. INFO 단계는 null", nullable = true)
        Set<ActionType> allowedActions, Boolean guided, Material material, AnswerSpec answerSpec) {
    public TutorialStepResponse {
        if (allowedActions != null) {
            allowedActions = Set.copyOf(allowedActions);
        }
    }
}
