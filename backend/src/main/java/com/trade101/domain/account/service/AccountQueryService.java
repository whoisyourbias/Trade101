package com.trade101.domain.account.service;

import com.trade101.domain.account.dto.AccountDepositResponse;
import com.trade101.domain.account.gateway.AccountQueryGateway;
import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import java.time.Clock;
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

    public AccountDepositResponse getDeposit(Identity identity) {
        sessions.requireCurrent(identity);
        var deposit = gateway.getDeposit(identity.memberId());
        sessions.requireCurrent(identity);
        return new AccountDepositResponse(deposit.depositAmount(), deposit.availableOrderAmount(),
                deposit.estimatedDepositD1(), deposit.estimatedDepositD2(), clock.instant());
    }
}
