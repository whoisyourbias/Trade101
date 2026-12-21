package com.trade101.domain.tutor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;

public record StepPortfolioRequest(
        @Schema(description = "진입할 단계 ID", example = "s2") @NotBlank String stepId,
        @Schema(description = "대상 앞의 모든 실습 단계를 끝낸 기록. 앞에 실습 단계가 없으면 빈 배열입니다.")
        @NotNull List<TutorActionRequest> actions) {
}
