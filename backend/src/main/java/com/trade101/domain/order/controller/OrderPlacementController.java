package com.trade101.domain.order.controller;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.order.dto.OrderAcceptedResponse;
import com.trade101.domain.order.dto.PlaceOrderRequest;
import com.trade101.domain.order.service.OrderPlacementService;
import com.trade101.global.response.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/me/orders")
@Tag(name = "주문 실행", description = """
        세션·CSRF 인증이 필요합니다. 동일 주문의 재요청에는 같은 UUID 키를 유지하세요.
        새 키는 동일 내용이어도 새 주문입니다. 결과 미확인 시 새 키로 주문하지 말고 주문 내역을 확인하세요.
        NOT_SENT만 같은 키로 재시도하며, 다른 상태는 재전송 없이 저장 결과를 반환합니다. 키는 만료되지 않습니다.
        """)
@SecurityRequirement(name = "memberSession")
@ApiResponses({
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "접수 확인. 체결 완료가 아닙니다."),
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "INVALID_INPUT: 입력·UUID 형식 오류 또는 키움 입력·종목 거절. 토큰 준비 실패 시 KIWOOM_CREDENTIAL_INVALID"),
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "AUTH_REQUIRED: 로그인 필요"),
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "CSRF_INVALID, KIWOOM_CONNECTION_REQUIRED 또는 토큰 준비 단계의 KIWOOM_IP_UNREGISTERED"),
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "IDEMPOTENCY_KEY_CONFLICT: 같은 키에 다른 내용. ORDER_PROCESSING: 처리 중, 같은 키로 확인"),
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "422", description = "ORDER_REJECTED: 장종료·가격 범위·매도가능수량·증거금 부족 거절"),
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "429", description = "KIWOOM_RATE_LIMIT: 주문 전송 전 한도 대기 실패. 같은 키로 재시도"),
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "502", description = "ORDER_RESULT_UNKNOWN: 응답 확인 불가 또는 키움 호출 후 결과 저장 실패. 접수됐을 수 있으니 주문 내역 확인. 자동 재전송 없음. 주문 전 토큰 준비 실패는 KIWOOM_UPSTREAM_ERROR"),
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "500", description = "INTERNAL_ERROR: 최초 로그 생성·미전송 결과 저장 등 내부 오류. 같은 키 유지, 새 키로 자동 재제출 금지")
})
public class OrderPlacementController {
    private final OrderPlacementService service;

    public OrderPlacementController(OrderPlacementService service) {
        this.service = service;
    }

    @PostMapping("/buy")
    @Operation(summary = "모의투자 매수 주문")
    public ApiResponse<OrderAcceptedResponse> buy(@Parameter(hidden = true) @AuthenticationPrincipal Identity identity,
            @Parameter(required = true, description = "클라이언트 생성 UUID. 같은 주문 재요청은 같은 키, 새 주문은 새 키")
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = PlaceOrderRequest.class)))
            @RequestBody JsonNode body, HttpServletRequest request, HttpServletResponse response) {
        return place(identity, key, "BUY", body, request, response);
    }

    @PostMapping("/sell")
    @Operation(summary = "모의투자 매도 주문")
    public ApiResponse<OrderAcceptedResponse> sell(@Parameter(hidden = true) @AuthenticationPrincipal Identity identity,
            @Parameter(required = true, description = "클라이언트 생성 UUID. 같은 주문 재요청은 같은 키, 새 주문은 새 키")
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = PlaceOrderRequest.class)))
            @RequestBody JsonNode body, HttpServletRequest request, HttpServletResponse response) {
        return place(identity, key, "SELL", body, request, response);
    }

    private ApiResponse<OrderAcceptedResponse> place(Identity identity, String key, String action, JsonNode body,
            HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResponse.ok(service.place(identity, key, (String) request.getAttribute(OrderRequestIdFilter.ATTRIBUTE), action, body));
    }
}
