package com.trade101.domain.tutor.controller;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.tutor.dto.CheckpointResponse;
import com.trade101.domain.tutor.dto.CompletionResponse;
import com.trade101.domain.tutor.dto.QuizAttemptRequest;
import com.trade101.domain.tutor.dto.QuizAttemptResponse;
import com.trade101.domain.tutor.dto.StepPortfolioRequest;
import com.trade101.domain.tutor.dto.StepPortfolioResponse;
import com.trade101.domain.tutor.dto.TutorActionsRequest;
import com.trade101.domain.tutor.dto.TutorialDetailResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "튜터 튜토리얼", description = "로그인만 필요하며 키움 연결 없이 가상 시나리오를 진행합니다. 모든 응답은 no-store입니다.")
@SecurityRequirement(name = "memberSession")
@ApiResponses({
    @ApiResponse(responseCode = "401", description = "AUTH_REQUIRED: 로그인 필요"),
    @ApiResponse(responseCode = "404", description = "NOT_FOUND: 없는 튜토리얼·완료 또는 다른 회원의 완료")
})
public interface TutorApi {
    @Operation(summary = "튜토리얼 상세 조회", description = "영역, 실습 안내와 ANSWER 자료·입력 형식을 공개하고 정답·모범 행동·피드백·퀴즈는 숨깁니다.")
    @ApiResponse(responseCode = "200", description = "튜토리얼 공개 안내")
    com.trade101.global.response.ApiResponse<TutorialDetailResponse> getTutorial(
            @Parameter(hidden = true) Identity identity,
            @Parameter(required = true, description = "튜토리얼 ID") String tutorialId);

    @Operation(summary = "튜토리얼 체크포인트 판정", description = """
            이번 시도 적용 직후 가격으로 평가합니다. 실현손익은 회차 누계이고 비중은 현금을 제외한 주식 평가액 기준입니다.
            처음부터 이번 시도까지의 기록을 다시 계산해 마지막 시도를 판정합니다. 기록을 저장하거나 외부 API를 호출하지 않습니다.
            REJECTED 시도는 다음 요청의 기록에서 제외합니다. 첫 오답은 단서를 제공합니다.
            두 번째 오답이면 ACTION은 모범 행동을 적용하고 ANSWER는 가상 계좌를 유지하고 revealedAnswer와 feedback에 해당 정답과 근거만 공개합니다.
            이번 답변 오류는 INVALID_INPUT, 과거 기록 오류는 TUTOR_ACTION_LOG_INVALID입니다.
            """, parameters = @Parameter(name = "X-CSRF-TOKEN", in = ParameterIn.HEADER, required = true,
                    description = "회원 세션의 CSRF 토큰"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "이번 시도의 판정과 가상 잔고"),
        @ApiResponse(responseCode = "400", description = "INVALID_INPUT: 형식 오류, TUTOR_ACTION_LOG_INVALID: 빈 기록·필드·단계 순서·횟수 위반"),
        @ApiResponse(responseCode = "403", description = "CSRF_INVALID: CSRF 토큰 누락 또는 불일치")
    })
    com.trade101.global.response.ApiResponse<CheckpointResponse> check(
            @Parameter(hidden = true) Identity identity,
            @Parameter(required = true, description = "튜토리얼 ID") String tutorialId,
            @RequestBody(required = true) TutorActionsRequest body);

    @Operation(summary = "튜토리얼 단계 진입 잔고 조회", description = """
            진입 시점의 주식 평가액과 현금 포함 총자산을 구분합니다. 금액은 원 단위, 백분율은 소수 둘째 자리로 반올림합니다.
            판정하지 않고 저장하지 않는 조회입니다. 대상 단계 tick까지 지나가는 tick의 체결을 반영하며 미체결 주문은 취소하지 않습니다.
            기록은 대상 앞의 모든 ACTION·ANSWER 단계를 끝내야 하며 대상 단계나 이후 단계의 시도와 REJECTED 시도는 포함할 수 없습니다.
            대상 앞에 ACTION·ANSWER 단계가 없을 때만 빈 기록을 허용합니다. 외부 API를 호출하지 않습니다.
            """, parameters = @Parameter(name = "X-CSRF-TOKEN", in = ParameterIn.HEADER, required = true,
                    description = "회원 세션의 CSRF 토큰"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "대상 단계 ID와 진입 시점의 가상 잔고"),
        @ApiResponse(responseCode = "400", description = "INVALID_INPUT: 누락·공백·없는 stepId 또는 actions 누락, TUTOR_ACTION_LOG_INVALID: 기록 규칙 위반"),
        @ApiResponse(responseCode = "403", description = "CSRF_INVALID: CSRF 토큰 누락 또는 불일치")
    })
    com.trade101.global.response.ApiResponse<StepPortfolioResponse> getStepPortfolio(
            @Parameter(hidden = true) Identity identity,
            @Parameter(required = true, description = "튜토리얼 ID") String tutorialId,
            @RequestBody(required = true) StepPortfolioRequest body);

    @Operation(summary = "튜토리얼 완료", description = """
            모든 ACTION·ANSWER 단계가 끝난 기록을 다시 계산해 완료 이력을 저장합니다. 요청할 때마다 새 완료 이력을 만듭니다.
            완료 ID와 정답·해설·최종 피드백을 제외한 퀴즈 문항을 반환합니다.
            """, parameters = @Parameter(name = "X-CSRF-TOKEN", in = ParameterIn.HEADER, required = true,
                    description = "회원 세션의 CSRF 토큰"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "완료 통계와 정답 없는 퀴즈"),
        @ApiResponse(responseCode = "400", description = "INVALID_INPUT: 형식 오류, TUTOR_ACTION_LOG_INVALID: 미완료 또는 기록 위반"),
        @ApiResponse(responseCode = "403", description = "CSRF_INVALID: CSRF 토큰 누락 또는 불일치")
    })
    com.trade101.global.response.ApiResponse<CompletionResponse> complete(
            @Parameter(hidden = true) Identity identity,
            @Parameter(required = true, description = "튜토리얼 ID") String tutorialId,
            @RequestBody(required = true) TutorActionsRequest body);

    @Operation(summary = "튜토리얼 퀴즈 제출", description = """
            본인의 완료 이력에 퀴즈를 한 번 제출합니다. 모든 문항에 중복 없이 하나씩 답해야 합니다.
            콘텐츠 문항 순서로 정답·해설과 점수를 반환합니다. 틀린 개념은 문항 순서대로 중복 없이 반환하며
            최종 피드백은 통과 여부에 맞는 템플릿(source: TEMPLATE)입니다. 동시 제출도 한 건만 저장합니다.
            """, parameters = @Parameter(name = "X-CSRF-TOKEN", in = ParameterIn.HEADER, required = true,
                    description = "회원 세션의 CSRF 토큰"))
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "점수·문항별 채점·템플릿 최종 피드백"),
        @ApiResponse(responseCode = "400", description = "INVALID_INPUT: 누락·중복·없는 문항 또는 보기 ID"),
        @ApiResponse(responseCode = "403", description = "CSRF_INVALID: CSRF 토큰 누락 또는 불일치"),
        @ApiResponse(responseCode = "409", description = "TUTOR_QUIZ_LOCKED: 이미 제출한 완료(동시 제출 포함)")
    })
    com.trade101.global.response.ApiResponse<QuizAttemptResponse> submit(
            @Parameter(hidden = true) Identity identity,
            @Parameter(required = true, description = "본인의 튜토리얼 완료 ID") long completionId,
            @RequestBody(required = true) QuizAttemptRequest body);
}
