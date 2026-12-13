package com.trade101.domain.account.controller;

import com.trade101.domain.account.dto.AccountBalanceResponse;
import com.trade101.domain.account.dto.AccountDepositResponse;
import com.trade101.domain.account.service.AccountQueryService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.global.response.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/me/account")
public class AccountQueryController {
    private final AccountQueryService service;

    public AccountQueryController(AccountQueryService service) {
        this.service = service;
    }

    @GetMapping("/balance")
    @Operation(summary = "모의투자 잔고 페이지 조회")
    public ApiResponse<AccountBalanceResponse> balance(
            @AuthenticationPrincipal Identity identity, @RequestParam(required = false) String cursor,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResponse.ok(service.getBalance(identity, cursor));
    }

    @GetMapping("/deposit")
    @Operation(summary = "모의투자 예수금 조회")
    public ApiResponse<AccountDepositResponse> deposit(@AuthenticationPrincipal Identity identity,
            HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return ApiResponse.ok(service.getDeposit(identity));
    }
}
