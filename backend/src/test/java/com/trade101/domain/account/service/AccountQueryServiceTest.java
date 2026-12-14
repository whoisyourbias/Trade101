package com.trade101.domain.account.service;

import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;
import com.trade101.domain.account.gateway.AccountQueryGateway;
import com.trade101.domain.member.service.MemberSessionService;
import com.trade101.domain.member.service.MemberSessionService.Identity;
import com.trade101.global.error.BusinessException;
import com.trade101.global.error.ErrorCode;
import java.time.*;
import java.util.Optional;
import org.junit.jupiter.api.*;

class AccountQueryServiceTest {
    final AccountQueryGateway gateway = mock(AccountQueryGateway.class);
    final MemberSessionService sessions = mock(MemberSessionService.class);
    final Identity identity = new Identity(12, 1, "session");
    final Instant now = Instant.parse("2026-12-13T00:00:00Z");
    final AccountQueryService service = new AccountQueryService(gateway, sessions, Clock.fixed(now, ZoneOffset.UTC));

    @Test
    @DisplayName("로그인 회원만 선택하고 조회 완료 시각을 설정한다")
    void getDeposit_returnsCompletionTime_authenticatedMember() {
        // given
        when(gateway.getDeposit(12L)).thenReturn(new AccountQueryGateway.Deposit(null, null, null, null));
        // when
        var result = service.getDeposit(identity);
        // then
        assertThat(result.queriedAt()).isEqualTo(now);
        verify(sessions, times(2)).requireCurrent(identity);
        verify(gateway).getDeposit(12L);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"", " ", "bad\r\nheader", "123456789012345678901234567890123456789012345678901"})
    @DisplayName("빈 값과 헤더로 전달할 수 없는 커서는 외부 조회 전에 거절한다")
    void getBalance_rejectsBlankCursor_beforeGateway(String cursor) {
        // given
        // when
        var failure = catchThrowableOfType(BusinessException.class, () -> service.getBalance(identity, cursor));
        // then
        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
        verifyNoInteractions(gateway);
    }

    @Test
    @DisplayName("조회 도중 세션이 무효화되면 결과를 반환하지 않는다")
    void getDeposit_rejectsResult_sessionRevokedDuringQuery() {
        // given
        when(gateway.getDeposit(12L)).thenReturn(new AccountQueryGateway.Deposit(null, null, null, null));
        doNothing().doThrow(new BusinessException(ErrorCode.AUTH_REQUIRED)).when(sessions).requireCurrent(identity);
        // when
        var failure = catchThrowableOfType(BusinessException.class, () -> service.getDeposit(identity));
        // then
        assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.AUTH_REQUIRED);
    }
}
