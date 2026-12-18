package com.trade101.domain.order.controller;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.order.dto.AmendOrderRequest;
import com.trade101.domain.order.dto.CancelOrderRequest;
import com.trade101.domain.order.dto.OrderAcceptedResponse;
import com.trade101.domain.order.dto.PlaceOrderRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Tag(name = "주문 실행", description = """
        세션·CSRF 인증이 필요합니다. 동일 주문의 재요청에는 같은 UUID 키를 유지하세요.
        새 키는 동일 내용이어도 새 주문입니다. 결과 미확인 시 새 키로 주문하지 말고 주문 내역을 확인하세요.
        NOT_SENT만 같은 키로 재시도하며, 다른 상태는 재전송 없이 저장 결과를 반환합니다. 키는 만료되지 않습니다.
        """)
@SecurityRequirement(name = "memberSession")
@ApiResponses({
    @ApiResponse(responseCode = "200", description = "접수 확인. 체결 완료가 아닙니다."),
    @ApiResponse(responseCode = "400", description = "INVALID_INPUT: 중복 JSON 키, 입력·UUID 형식 오류 또는 키움 입력·종목 거절. 토큰 준비 실패 시 KIWOOM_CREDENTIAL_INVALID"),
    @ApiResponse(responseCode = "401", description = "AUTH_REQUIRED: 로그인 필요"),
    @ApiResponse(responseCode = "403", description = "CSRF_INVALID, KIWOOM_CONNECTION_REQUIRED 또는 토큰 준비 단계의 KIWOOM_IP_UNREGISTERED"),
    @ApiResponse(responseCode = "409", description = "IDEMPOTENCY_KEY_CONFLICT: 같은 키에 다른 내용. ORDER_PROCESSING: 처리 중, 같은 키로 확인"),
    @ApiResponse(responseCode = "422", description = "ORDER_MARKET_CLOSED: 장종료·영업일 아님. ORDER_REJECTED: 가격 범위·매도가능수량·증거금 부족 거절"),
    @ApiResponse(responseCode = "429", description = "KIWOOM_RATE_LIMIT: 주문 전송 전 한도 대기 실패. 같은 키로 재시도"),
    @ApiResponse(responseCode = "502", description = "ORDER_RESULT_UNKNOWN: 응답 확인 불가 또는 키움 호출 후 결과 저장 실패. 접수됐을 수 있으니 주문 내역 확인. 자동 재전송 없음. 주문 전 토큰 준비 실패는 KIWOOM_UPSTREAM_ERROR"),
    @ApiResponse(responseCode = "500", description = "INTERNAL_ERROR: 최초 로그 생성·미전송 결과 저장 등 내부 오류. 같은 키 유지, 새 키로 자동 재제출 금지")
})
public interface OrderPlacementApi {

    @Operation(summary = "모의투자 매수 주문")
    com.trade101.global.response.ApiResponse<OrderAcceptedResponse> buy(@Parameter(hidden = true) Identity identity,
            @Parameter(required = true, description = "클라이언트 생성 UUID. 같은 주문 재요청은 같은 키, 새 주문은 새 키")
            String key,
            @RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = PlaceOrderRequest.class)))
            PlaceOrderRequest body, HttpServletRequest request, HttpServletResponse response);

    @Operation(summary = "모의투자 매도 주문")
    com.trade101.global.response.ApiResponse<OrderAcceptedResponse> sell(@Parameter(hidden = true) Identity identity,
            @Parameter(required = true, description = "클라이언트 생성 UUID. 같은 주문 재요청은 같은 키, 새 주문은 새 키")
            String key,
            @RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = PlaceOrderRequest.class)))
            PlaceOrderRequest body, HttpServletRequest request, HttpServletResponse response);

    @Operation(summary = "모의투자 미체결 주문 가격 정정", description = "지정가 주문의 미체결 잔량에 새 가격을 요청합니다.",
            parameters = @Parameter(name = "X-CSRF-TOKEN", in = ParameterIn.HEADER, required = true,
                    description = "회원 세션의 CSRF 토큰"),
            responses = {
                @ApiResponse(responseCode = "200", description = "접수 확인과 새 주문번호"),
                @ApiResponse(responseCode = "400", description = "INVALID_INPUT 또는 KIWOOM_CREDENTIAL_INVALID")
            })
    @ApiResponse(responseCode = "422", description = "ORDER_REJECTED: 원주문 거절, ORDER_NOTHING_TO_CHANGE: 정정·취소할 수량 없음, ORDER_CHANGE_QUANTITY_EXCEEDED: 가능 수량 초과")
    com.trade101.global.response.ApiResponse<OrderAcceptedResponse> amend(@Parameter(hidden = true) Identity identity,
            @Parameter(required = true, description = "미체결 조회의 대상 주문번호. 선행 0 유지",
                    schema = @Schema(pattern = "[0-9]{1,7}", example = "0000139"))
            String targetOrderNumber,
            @Parameter(required = true, description = "클라이언트 생성 UUID. 같은 요청에는 같은 키",
                    schema = @Schema(type = "string", format = "uuid"))
            String key,
            @RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = AmendOrderRequest.class)))
            AmendOrderRequest body, HttpServletRequest request);

    @Operation(summary = "모의투자 미체결 주문 취소", description = "미체결 잔량의 취소를 요청합니다.",
            parameters = @Parameter(name = "X-CSRF-TOKEN", in = ParameterIn.HEADER, required = true,
                    description = "회원 세션의 CSRF 토큰"),
            responses = {
                @ApiResponse(responseCode = "200", description = "접수 확인과 새 주문번호"),
                @ApiResponse(responseCode = "400", description = "INVALID_INPUT 또는 KIWOOM_CREDENTIAL_INVALID")
            })
    @ApiResponse(responseCode = "422", description = "ORDER_REJECTED: 원주문 거절, ORDER_NOTHING_TO_CHANGE: 정정·취소할 수량 없음, ORDER_CHANGE_QUANTITY_EXCEEDED: 가능 수량 초과")
    com.trade101.global.response.ApiResponse<OrderAcceptedResponse> cancel(@Parameter(hidden = true) Identity identity,
            @Parameter(required = true, description = "미체결 조회의 대상 주문번호. 선행 0 유지",
                    schema = @Schema(pattern = "[0-9]{1,7}", example = "0000139"))
            String targetOrderNumber,
            @Parameter(required = true, description = "클라이언트 생성 UUID. 같은 요청에는 같은 키",
                    schema = @Schema(type = "string", format = "uuid"))
            String key,
            @RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = CancelOrderRequest.class)))
            CancelOrderRequest body, HttpServletRequest request);
}
