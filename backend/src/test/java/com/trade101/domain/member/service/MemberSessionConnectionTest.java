package com.trade101.domain.member.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.trade101.domain.member.repository.MemberRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class MemberSessionConnectionTest {
    private final MemberRepository members = mock(MemberRepository.class);
    private final Clock clock = mock(Clock.class);
    private final MemberSessionService sessions = new MemberSessionService(members, new MemberLifecycle(),
            clock, event -> {}, Duration.ofMinutes(30));

    @Test
    @DisplayName("조회마다 인증 버전과 연결 버전을 함께 검사하고 이전 결과를 재사용하지 않는다")
    void isCurrentConnection_checksBothVersions_eachTime() {
        // given
        when(clock.instant()).thenReturn(Instant.EPOCH);
        var identity = sessions.open(new MockHttpServletRequest(), 7L, 1L);
        when(members.authenticatedConnectionVersion(7L, 1L)).thenReturn(Optional.of(4L))
                .thenReturn(Optional.of(5L)).thenReturn(Optional.empty());

        // when
        boolean current = sessions.isCurrentConnection(identity, 4L);
        boolean replaced = sessions.isCurrentConnection(identity, 4L);
        boolean reset = sessions.isCurrentConnection(identity, 5L);

        // then
        assertThat(current).isTrue();
        assertThat(replaced).isFalse();
        assertThat(reset).isFalse();
        verify(members, times(3)).authenticatedConnectionVersion(7L, 1L);
        verify(members, never()).connectionVersion(7L);
        verify(members, never()).authVersion(7L);
    }

    @Test
    @DisplayName("회원 조회 도중 만료된 세션은 차단하며 다음 검사에서 DB를 조회하지 않는다")
    void isCurrentConnection_rejectsExpiredSession_deadlineReachedDuringRead() {
        // given
        when(clock.instant()).thenReturn(Instant.EPOCH, Instant.EPOCH, Instant.EPOCH.plusSeconds(1800));
        var identity = sessions.open(new MockHttpServletRequest(), 7L, 1L);
        when(members.authenticatedConnectionVersion(7L, 1L)).thenReturn(Optional.of(4L));

        // when
        boolean expired = sessions.isCurrentConnection(identity, 4L);
        boolean retried = sessions.isCurrentConnection(identity, 4L);

        // then
        assertThat(expired).isFalse();
        assertThat(retried).isFalse();
        verify(members).authenticatedConnectionVersion(7L, 1L);
    }
}
