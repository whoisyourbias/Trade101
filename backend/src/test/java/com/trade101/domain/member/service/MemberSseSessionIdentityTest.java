package com.trade101.domain.member.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.trade101.global.sse.SseConnectionRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

class MemberSseSessionIdentityTest {
    @Test
    @DisplayName("회원 세션이 만료되면 초기 인증과 스트림 검사를 거절한다")
    void authorization_rejectsExpiredSession_validSessionThenExpired() {
        // given
        var sessions = mock(MemberSessionService.class);
        var member = new MemberSessionService.Identity(7, 1, "login");
        var request = new MockHttpServletRequest();
        request.setUserPrincipal(new UsernamePasswordAuthenticationToken(member, null, java.util.List.of()));
        var identity = new MemberSseSessionIdentity(sessions, new SseConnectionRegistry(mock(ApplicationEventPublisher.class)),
                mock(ApplicationEventPublisher.class));
        when(sessions.isCurrent(member)).thenReturn(true, false, false);

        // when
        var owner = identity.authenticatedOwner(request);
        var streamAuthorization = identity.streamAuthorization(request);

        // then
        assertThat(owner).hasValue(new com.trade101.global.sse.SseMemberIdentity.Owner(7, "login"));
        assertThat(streamAuthorization.getAsBoolean()).isFalse();
        assertThat(identity.authenticatedOwner(request)).isEmpty();
    }
}
