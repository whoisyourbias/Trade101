package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.trade101.domain.member.service.MemberKiwoomConnectionService.ConnectionChanged;
import com.trade101.global.error.BusinessException;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomTokenProvider;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class KiwoomMemberTokenLifecycleTest {
    @Test
    @DisplayName("교체 전에 시작한 토큰 발급은 뒤늦게 완료돼도 새 연결과 서비스에 영향을 주지 않는다")
    void get_rejectsLateIssuance_whenConnectionChanges() throws Exception {
        // given
        var current = new AtomicBoolean(true);
        var previous = new KiwoomCredential("app", "old", new KiwoomCredential.MemberScope(1, 1), current::get);
        var replacement = new KiwoomCredential("app", "replacement", new KiwoomCredential.MemberScope(1, 2), () -> true);
        var service = new KiwoomCredential("service", "secret");
        var auth = mock(KiwoomAuthApi.class);
        var expires = Instant.EPOCH.plusSeconds(3600);
        var started = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        when(auth.issue(previous)).thenAnswer(ignored -> {
            started.countDown();
            assertThat(finish.await(5, TimeUnit.SECONDS)).isTrue();
            return new AccessToken("stale", expires);
        });
        var freshToken = new AccessToken("current", expires);
        var serviceToken = new AccessToken("service", expires);
        when(auth.issue(replacement)).thenReturn(freshToken);
        when(auth.issue(service)).thenReturn(serviceToken);
        var provider = new KiwoomTokenProvider(auth, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        var executor = Executors.newSingleThreadExecutor();

        try {
            var late = executor.submit(() -> provider.get(previous));
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

            // when
            current.set(false);
            provider.discardConnection(new ConnectionChanged(1, 1));
            finish.countDown();

            // then
            assertThatThrownBy(() -> late.get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> provider.get(previous)).isInstanceOf(BusinessException.class);
            assertThat(provider.get(replacement)).isSameAs(freshToken);
            assertThat(provider.get(service)).isSameAs(serviceToken);
        } finally {
            finish.countDown();
            executor.shutdownNow();
        }
    }
}
