package com.trade101.domain.tutor.controller;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.tutor.dto.LearningReportResponse;
import com.trade101.global.error.ErrorDetail;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "학습 리포트", description = "회원의 학습 평가와 AI 설명을 담은 리포트")
@SecurityRequirement(name = "memberSession")
public interface TutorReportApi {
    @Operation(summary = "저장된 최신 학습 리포트 조회", description = "발행 당시 저장본을 반환하며 GMS를 호출하지 않는다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "저장된 학습 리포트", headers = @Header(
                    name = "Cache-Control", required = true, schema = @Schema(type = "string", example = "no-store"))),
            @ApiResponse(responseCode = "401", description = "AUTH_REQUIRED: 회원 로그인이 필요합니다.",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReportError.class))),
            @ApiResponse(responseCode = "404", description = "TUTOR_REPORT_NOT_FOUND: 아직 만든 학습 리포트가 없어요.",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReportError.class)))
    })
    com.trade101.global.response.ApiResponse<LearningReportResponse> findLatest(@Parameter(hidden = true) Identity identity);

    @Operation(summary = "학습 리포트 생성", description = "튜토리얼 완료 이력이 필요하다. 이력이 같으면 저장본을 반환한다. 요청 본문 없이 CSRF 토큰 헤더를 보낸다.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "생성한 리포트 또는 저장본", headers = @Header(
                    name = "Cache-Control", required = true, schema = @Schema(type = "string", example = "no-store"))),
            @ApiResponse(responseCode = "401", description = "AUTH_REQUIRED: 회원 로그인이 필요합니다.",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReportError.class))),
            @ApiResponse(responseCode = "403", description = "CSRF_INVALID: CSRF 토큰을 확인해 주세요.",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReportError.class))),
            @ApiResponse(responseCode = "409", description = "TUTOR_REPORT_GENERATING: 학습 리포트를 만드는 중이에요.",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReportError.class))),
            @ApiResponse(responseCode = "422", description = "TUTOR_REPORT_NOT_ELIGIBLE: 튜토리얼을 한 번 이상 완료해 주세요.",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReportError.class))),
            @ApiResponse(responseCode = "502", description = "TUTOR_REPORT_GENERATION_FAILED: 학습 리포트를 만들지 못했어요.",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = ReportError.class)))
    })
    com.trade101.global.response.ApiResponse<LearningReportResponse> generate(@Parameter(hidden = true) Identity identity);

    @Schema(description = "공통 오류 응답")
    record ReportError(boolean success, @Schema(nullable = true) Object data, ErrorDetail error) {
    }
}
