package com.trade101.domain.account.dto;

import com.trade101.domain.account.gateway.AccountQueryGateway.BalanceSummary;
import com.trade101.domain.account.gateway.AccountQueryGateway.Holding;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

public record AccountBalanceResponse(
        @Schema(description = "계좌 요약. 페이지별 값을 합산하지 마세요. 누락된 항목은 null입니다.",
                requiredMode = Schema.RequiredMode.REQUIRED)
        BalanceSummary summary,
        @Schema(description = "이번 페이지의 보유 종목 목록. 없으면 []입니다.",
                requiredMode = Schema.RequiredMode.REQUIRED)
        List<Holding> holdings,
        @Schema(description = "다음 페이지가 있으면 true, 마지막 페이지이면 false.",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "false")
        boolean hasMore,
        @Schema(description = "다음 요청의 cursor에 보낼 값. URL 인코딩해서 전달하며, 마지막 페이지이면 null입니다.",
                requiredMode = Schema.RequiredMode.REQUIRED, nullable = true, example = "a+b/==")
        String nextCursor,
        @Schema(description = "서버 조회 완료 시각(UTC, RFC 3339). 데이터 생성 시각은 아닙니다.",
                requiredMode = Schema.RequiredMode.REQUIRED, example = "2026-12-13T00:00:00Z")
        Instant queriedAt) {}
