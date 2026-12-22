package com.trade101.domain.tutor.dto;

import com.trade101.domain.tutor.content.model.LearningArea;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.AdditionalPropertiesValue;
import java.util.List;

@Schema(requiredProperties = {"area", "tutorials"}, additionalProperties = AdditionalPropertiesValue.FALSE)
public record TutorHomeAreaResponse(
        LearningArea area,
        @Schema(description = "수업 순서(order) 오름차순이며 수업이 없으면 빈 배열입니다.")
        List<TutorHomeTutorialResponse> tutorials) {
    public TutorHomeAreaResponse {
        tutorials = List.copyOf(tutorials);
    }
}
