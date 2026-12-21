package com.trade101.domain.tutor.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.List;

public record TutorActionsRequest(
        @Schema(description = "처음부터 이번 시도까지의 기록. REJECTED 시도는 다음 요청에서 제외합니다.")
        @NotNull List<TutorActionRequest> actions) {
}
