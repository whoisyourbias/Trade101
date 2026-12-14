package com.trade101.domain.order.controller;

import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.order.dto.OrderQueryRequest;
import com.trade101.domain.order.dto.UnfilledOrdersResponse;
import com.trade101.domain.order.dto.OrderExecutionsResponse;
import com.trade101.domain.order.service.OrderQueryService;
import com.trade101.global.response.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/me/orders")
@Tag(name = "주문 조회", description = """
        로그인한 회원의 KRX 국내주식 모의투자 내역을 조회합니다. 요청 본문·CSRF 토큰·멱등성 키는 필요하지 않습니다.
        응답의 null은 값을 받지 못했다는 뜻이며 0과 구분하세요. 빈 목록은 []입니다.
        첫 조회에는 cursor를 생략하고, hasMore=true이면 nextCursor로 다음 페이지를 요청하세요.
        회원·계좌 연결·조회 종류·필터가 바뀌면 cursor를 버리고 첫 페이지부터 조회하세요.
        여러 페이지가 같은 시점의 데이터를 보장하지는 않습니다. page·size·날짜·주문번호 필터는 지원하지 않습니다.
        """)
@SecurityRequirement(name = "memberSession")
@ApiResponses({
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400",
            description = "INVALID_INPUT: 종목코드·방향·커서가 잘못되었거나 종목을 조회할 수 없습니다. KIWOOM_CREDENTIAL_INVALID: 키움 연결 정보를 다시 등록하세요.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class),
                    examples = @ExampleObject(value = """
                    {"success":false,"data":null,"error":{"code":"INVALID_INPUT","message":"잘못된 요청입니다."}}
                    """))),
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401",
            description = "AUTH_REQUIRED: 로그인하지 않았거나 세션이 만료되었습니다. 다시 로그인하세요.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class))),
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403",
            description = "KIWOOM_CONNECTION_REQUIRED: 사용 가능한 계좌를 연결하세요. KIWOOM_IP_UNREGISTERED: 연결 설정에 안내된 서버 IP를 키움에 등록하세요.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class))),
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "429",
            description = "KIWOOM_RATE_LIMIT: 호출 한도에 도달했습니다. 잠시 후 다시 조회하세요.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class))),
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "502",
            description = "KIWOOM_UPSTREAM_ERROR: 정상적인 조회 결과를 받지 못했습니다. 잠시 후 다시 조회하세요.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class))),
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "500",
            description = "INTERNAL_ERROR: 서버 오류로 조회를 완료하지 못했습니다.",
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class)))
})
public class OrderQueryController {
    private final OrderQueryService service;

    public OrderQueryController(OrderQueryService service) {
        this.service = service;
    }

    @GetMapping("/unfilled")
    @Operation(summary = "모의투자 미체결 페이지 조회", description = "해당 페이지의 미체결 내역과 다음 페이지 정보를 반환합니다. 목록은 반환된 순서대로 표시하세요.",
            responses = @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200",
                    description = "해당 페이지 내역과 다음 페이지 정보",
                    headers = @Header(name = "Cache-Control", schema = @Schema(type = "string", example = "no-store"))))
    public ApiResponse<UnfilledOrdersResponse> unfilled(@Parameter(hidden = true) @AuthenticationPrincipal Identity identity,
            @Parameter(description = "숫자 6자리 종목코드. 생략 시 전체 종목이며 빈 값은 허용하지 않습니다.",
                    example = "005930", schema = @Schema(pattern = "^[0-9]{6}$", minLength = 6, maxLength = 6))
            @RequestParam(required = false) String stockCode,
            @Parameter(description = "매수·매도 필터. ALL: 전체, BUY: 매수, SELL: 매도. 생략 시 ALL이며 빈 값은 허용하지 않습니다.",
                    schema = @Schema(allowableValues = {"ALL", "BUY", "SELL"}, defaultValue = "ALL"))
            @RequestParam(required = false) String side,
            @Parameter(description = """
                    첫 조회에는 생략하세요. 다음 페이지는 직전 nextCursor를 수정하지 않고 URL 인코딩해서 전달하세요.
                    예: a+b/== → cursor=a%2Bb%2F%3D%3D. 빈 값·공백만 있는 값·제어문자는 허용하지 않습니다.
                    """, example = "a+b/==", schema = @Schema(minLength = 1, maxLength = 50))
            @RequestParam(required = false) String cursor,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResponse.ok(service.getUnfilled(identity, new OrderQueryRequest(stockCode, side, cursor)));
    }

    @GetMapping("/executions")
    @Operation(summary = "모의투자 체결 페이지 조회", description = "해당 페이지의 체결 내역과 다음 페이지 정보를 반환합니다. orderedTime은 주문시간이며 체결시각이 아닙니다.",
            responses = @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200",
                    description = "해당 페이지 내역과 다음 페이지 정보",
                    headers = @Header(name = "Cache-Control", schema = @Schema(type = "string", example = "no-store"))))
    public ApiResponse<OrderExecutionsResponse> executions(@Parameter(hidden = true) @AuthenticationPrincipal Identity identity,
            @Parameter(description = "숫자 6자리 종목코드. 생략 시 전체 종목이며 빈 값은 허용하지 않습니다.",
                    example = "005930", schema = @Schema(pattern = "^[0-9]{6}$", minLength = 6, maxLength = 6))
            @RequestParam(required = false) String stockCode,
            @Parameter(description = "매수·매도 필터. ALL: 전체, BUY: 매수, SELL: 매도. 생략 시 ALL이며 빈 값은 허용하지 않습니다.",
                    schema = @Schema(allowableValues = {"ALL", "BUY", "SELL"}, defaultValue = "ALL"))
            @RequestParam(required = false) String side,
            @Parameter(description = """
                    첫 조회에는 생략하세요. 다음 페이지는 직전 nextCursor를 수정하지 않고 URL 인코딩해서 전달하세요.
                    예: a+b/== → cursor=a%2Bb%2F%3D%3D. 빈 값·공백만 있는 값·제어문자는 허용하지 않습니다.
                    """, example = "a+b/==", schema = @Schema(minLength = 1, maxLength = 50))
            @RequestParam(required = false) String cursor,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResponse.ok(service.getExecutions(identity, new OrderQueryRequest(stockCode, side, cursor)));
    }
}
