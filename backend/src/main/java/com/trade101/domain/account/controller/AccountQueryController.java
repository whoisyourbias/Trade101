package com.trade101.domain.account.controller;

import com.trade101.domain.account.dto.AccountBalanceResponse;
import com.trade101.domain.account.dto.AccountDepositResponse;
import com.trade101.domain.account.service.AccountQueryService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.global.response.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeIn;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/me/account")
@Tag(name = "계좌 조회", description = """
        로그인한 회원의 KRX 국내주식 모의투자 계좌를 조회합니다. CSRF 토큰과 멱등성 키는 필요하지 않습니다.
        응답에서 null은 값을 받지 못했다는 뜻이며, 0과 구분해야 합니다.
        """)
@SecurityScheme(name = "memberSession", type = SecuritySchemeType.APIKEY,
        in = SecuritySchemeIn.COOKIE, paramName = "JSESSIONID", description = "로그인으로 발급된 세션 쿠키")
@SecurityRequirement(name = "memberSession")
@ApiResponses({
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400",
            description = """
            - `INVALID_INPUT`: 요청 값이 잘못되었습니다. 잔고 조회라면 `cursor` 형식을 확인하세요.
            - `KIWOOM_CREDENTIAL_INVALID`: 등록된 앱키·시크릿키를 사용할 수 없습니다. 키움 연결 정보를 다시 등록하세요.
            """,
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class),
                    examples = {
                        @ExampleObject(name = "KIWOOM_CREDENTIAL_INVALID", value = """
                        {"success":false,"data":null,"error":{"code":"KIWOOM_CREDENTIAL_INVALID","message":"키움 자격증명을 다시 등록해 주세요."}}
                        """),
                        @ExampleObject(name = "INVALID_INPUT", value = """
                        {"success":false,"data":null,"error":{"code":"INVALID_INPUT","message":"잘못된 요청입니다."}}
                        """)
                    })),
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401",
            description = """
            `AUTH_REQUIRED`: 로그인하지 않았거나 세션이 만료되었습니다. 다시 로그인하세요.
            """,
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class),
                    examples = @ExampleObject(value = """
                        {"success":false,"data":null,"error":{"code":"AUTH_REQUIRED","message":"로그인이 필요합니다."}}
                        """))),
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403",
            description = """
            - `KIWOOM_CONNECTION_REQUIRED`: 사용 가능한 계좌 연결이 없습니다. 모의투자 계좌를 연결하세요.
            - `KIWOOM_IP_UNREGISTERED`: 서버 IP가 키움에 등록되지 않았습니다. 연결 설정에 안내된 IP를 등록하세요.
            """,
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class),
                    examples = {
                        @ExampleObject(name = "KIWOOM_CONNECTION_REQUIRED", value = """
                        {"success":false,"data":null,"error":{"code":"KIWOOM_CONNECTION_REQUIRED","message":"키움 모의투자 계좌를 연결해 주세요."}}
                        """),
                        @ExampleObject(name = "KIWOOM_IP_UNREGISTERED", value = """
                        {"success":false,"data":null,"error":{"code":"KIWOOM_IP_UNREGISTERED","message":"키움에 서버 IP를 등록해 주세요."}}
                        """)
                    })),
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "429",
            description = """
            `KIWOOM_RATE_LIMIT`: 호출 한도에 도달했습니다. 잠시 기다린 뒤 다시 조회하세요.
            """,
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class),
                    examples = @ExampleObject(value = """
                        {"success":false,"data":null,"error":{"code":"KIWOOM_RATE_LIMIT","message":"잠시 후 다시 시도해 주세요."}}
                        """))),
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "502",
            description = """
            `KIWOOM_UPSTREAM_ERROR`: 키움에서 정상적인 조회 결과를 받지 못했습니다. 잠시 후 다시 조회하고, 반복되면 운영자에게 문의하세요.
            """,
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class),
                    examples = @ExampleObject(value = """
                        {"success":false,"data":null,"error":{"code":"KIWOOM_UPSTREAM_ERROR","message":"키움 요청을 처리할 수 없습니다."}}
                        """))),
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "500",
            description = """
            `INTERNAL_ERROR`: 서버 오류로 조회를 완료하지 못했습니다.
            """,
            content = @Content(mediaType = "application/json", schema = @Schema(implementation = ApiResponse.class),
                    examples = @ExampleObject(value = """
                        {"success":false,"data":null,"error":{"code":"INTERNAL_ERROR","message":"서버 오류가 발생했습니다."}}
                        """)))
})
public class AccountQueryController {
    private final AccountQueryService service;

    public AccountQueryController(AccountQueryService service) {
        this.service = service;
    }

    @GetMapping("/balance")
    @Operation(summary = "모의투자 잔고 페이지 조회", description = """
            계좌 요약과 보유 종목을 한 페이지씩 조회합니다. 요청 본문은 없습니다.

            - 첫 조회에는 `cursor`를 생략하세요. 다음 페이지는 응답의 `nextCursor`로 요청하세요.
            - `hasMore`가 false이면 마지막 페이지입니다. `page`와 `size`는 지원하지 않습니다.
            - `summary`는 페이지별로 더하지 마세요. 다음 페이지에서 빠진 요약 값은 null입니다.
            - 여러 페이지의 데이터가 모두 같은 시점을 기준으로 한다고 보장하지 않습니다.
            """, responses = {
                @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "계좌 요약·해당 페이지 보유 종목·다음 페이지 정보",
                        headers = @Header(name = "Cache-Control", schema = @Schema(type = "string", example = "no-store")))
            })
    public ApiResponse<AccountBalanceResponse> balance(
            @Parameter(hidden = true) @AuthenticationPrincipal Identity identity,
            @Parameter(description = """
                    첫 조회에는 생략하고, 다음 페이지는 직전 응답의 nextCursor를 수정하지 않고 URL 인코딩해서 보내세요.
                    예: a+b/== → cursor=a%2Bb%2F%3D%3D
                    최대 50자이며 빈 값·공백만 있는 값·제어문자는 허용하지 않습니다.
                    회원이나 계좌 연결이 바뀌면 생략하고 첫 페이지부터 조회하세요.
                    """, example = "a+b/==", schema = @Schema(minLength = 1, maxLength = 50))
            @RequestParam(required = false) String cursor,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResponse.ok(service.getBalance(identity, cursor));
    }

    @GetMapping("/deposit")
    @Operation(summary = "모의투자 예수금 조회", description = """
            예수금, 주문가능금액, D+1·D+2 추정예수금을 조회합니다.
            요청 본문과 조회 파라미터는 없습니다.

            예수금과 주문가능금액은 서로 다르며, 주문가능금액만으로 특정 종목의 매수가능수량을 확정할 수는 없습니다.
            """, responses = @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "200", description = "예수금·주문가능금액·D+1/D+2 추정예수금·조회 완료 시각",
                    headers = @Header(name = "Cache-Control", schema = @Schema(type = "string", example = "no-store"))))
    public ApiResponse<AccountDepositResponse> deposit(@Parameter(hidden = true) @AuthenticationPrincipal Identity identity,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResponse.ok(service.getDeposit(identity));
    }
}
