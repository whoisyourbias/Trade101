package com.trade101.domain.account.service;

import com.trade101.domain.account.dto.AccountBalanceResponse;
import com.trade101.domain.account.dto.AccountDepositResponse;
import com.trade101.domain.account.gateway.AccountQueryGateway;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.Clock;
import java.util.Optional;
import org.springframework.stereotype.Service;

@Service
public class AccountQueryService {
    private final AccountQueryGateway gateway;
    private final MemberSessionService sessions;
    private final Clock clock;

    public AccountQueryService(AccountQueryGateway gateway, MemberSessionService sessions, Clock clock) {
        this.gateway = gateway;
        this.sessions = sessions;
        this.clock = clock;
    }

    public AccountBalanceResponse getBalance(Identity identity, String cursor) {
        sessions.requireCurrent(identity);
        if (invalidCursor(cursor)) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        var balance = gateway.getBalance(identity.memberId(), Optional.ofNullable(cursor));
        sessions.requireCurrent(identity);
        return new AccountBalanceResponse(balance.summary(), balance.holdings(),
                balance.nextCursor() != null, balance.nextCursor(), clock.instant());
    }

    private boolean invalidCursor(String cursor) {
        return cursor != null && (cursor.isBlank() || cursor.length() > 50
                || cursor.chars().anyMatch(c -> c < 32 || c == 127));
    }

    public AccountDepositResponse getDeposit(Identity identity) {
        sessions.requireCurrent(identity);
        var deposit = gateway.getDeposit(identity.memberId());
        sessions.requireCurrent(identity);
        return new AccountDepositResponse(deposit.depositAmount(), deposit.availableOrderAmount(),
                deposit.estimatedDepositD1(), deposit.estimatedDepositD2(), clock.instant());
    }
}
