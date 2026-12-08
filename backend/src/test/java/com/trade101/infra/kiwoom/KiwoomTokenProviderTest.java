package com.trade101.infra.kiwoom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.auth.KiwoomCredential;
import com.trade101.infra.kiwoom.auth.KiwoomTokenProvider;
import com.trade101.infra.kiwoom.error.KiwoomException;
import com.trade101.infra.kiwoom.support.KiwoomTestTime;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class KiwoomTokenProviderTest {
    private final KiwoomCredential credential = new KiwoomCredential("app", "secret");
    private final KiwoomTestTime clock = new KiwoomTestTime(Instant.EPOCH);
    private final KiwoomAuthApi auth = mock(KiwoomAuthApi.class);
    private final KiwoomTokenProvider tokens = new KiwoomTokenProvider(auth, clock);
    private final AccessToken first = new AccessToken("first", Instant.EPOCH.plusSeconds(120));

    @ParameterizedTest
    @ValueSource(longs = {61, 60, 59, 0, -1})
    void observesRefreshBoundary(long secondsLeft) {
        var fresh = new AccessToken("fresh", Instant.MAX);
        when(auth.issue(credential)).thenReturn(first, fresh);
        assertThat(tokens.get(credential)).isSameAs(first);

        clock.advance(Duration.ofSeconds(120 - secondsLeft));

        assertThat(tokens.get(credential)).isSameAs(secondsLeft > 60 ? first : fresh);
        verify(auth, times(secondsLeft > 60 ? 1 : 2)).issue(credential);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void preservesNewGenerationAfterLateRevocationAndRecoversAfterFailedIssue(boolean invalidToken) {
        var failure = KiwoomException.upstream();
        var next = new AccessToken("first", Instant.MAX);
        when(auth.issue(credential)).thenThrow(failure).thenReturn(first, next);
        assertThatThrownBy(() -> tokens.get(credential)).isSameAs(failure);
        assertThat(tokens.get(credential)).isSameAs(first);
        doAnswer(invocation -> {
            tokens.invalidate(credential, first);
            assertThat(tokens.get(credential)).isSameAs(next);
            if (invalidToken) {
                KiwoomException.check(true, 8005);
            }
            throw KiwoomException.revocationUnconfirmed();
        }).when(auth).revoke(credential, first);

        assertThatThrownBy(() -> tokens.revoke(credential)).isInstanceOfSatisfying(KiwoomException.class,
                error -> assertThat(error.isInvalidToken()).isEqualTo(invalidToken));
        assertThat(tokens.get(credential)).isSameAs(next);
        verify(auth, times(3)).issue(credential);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void sharesInFlightIssuanceAndDoesNotBlockOtherKeys(boolean succeeds) throws Exception {
        var issuanceStarted = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var failure = KiwoomException.upstream();
        var other = new KiwoomCredential("other", "secret");
        when(auth.issue(other)).thenReturn(new AccessToken("other", Instant.MAX));
        when(auth.issue(credential)).thenAnswer(invocation -> {
            issuanceStarted.countDown();
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            if (!succeeds) {
                throw failure;
            }
            return first;
        }).thenReturn(first);

        var issuer = new FutureTask<>(() -> tokens.get(credential));
        var follower = new FutureTask<>(() -> tokens.get(credential));
        var firstThread = new Thread(issuer, "kiwoom-test-issuer");
        var secondThread = new Thread(follower, "kiwoom-test-follower");
        firstThread.start();
        try {
            assertThat(issuanceStarted.await(5, TimeUnit.SECONDS)).isTrue();
            secondThread.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (secondThread.getState() != Thread.State.WAITING && !follower.isDone()
                    && System.nanoTime() < deadline) {
                Thread.sleep(1);
            }
            assertThat(secondThread.getState()).isEqualTo(Thread.State.WAITING);
            assertThat(tokens.get(other).value()).isEqualTo("other");
            release.countDown();

            if (succeeds) {
                assertThat(issuer.get(5, TimeUnit.SECONDS)).isSameAs(first);
                assertThat(follower.get(5, TimeUnit.SECONDS)).isSameAs(first);
            } else {
                assertThatThrownBy(() -> issuer.get(5, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class).cause().isSameAs(failure);
                assertThatThrownBy(() -> follower.get(5, TimeUnit.SECONDS))
                        .isInstanceOf(ExecutionException.class).cause().isSameAs(failure);
            }
            verify(auth).issue(credential);
            assertThat(tokens.get(credential)).isSameAs(first);
            verify(auth, times(succeeds ? 1 : 2)).issue(credential);
        } finally {
            release.countDown();
            firstThread.join(5000);
            secondThread.join(5000);
        }
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    @DisplayName("만료된 발급 결과는 발급자와 대기자 모두 거절하고 다음 호출에서 다시 발급한다")
    void get_rejectsExpiredIssuance_whenCallersShareARefresh(long expirySeconds) throws Exception {
        // given
        var member = new KiwoomCredential("demo", "secret", new KiwoomCredential.MemberScope(1, 1), () -> true);
        var expired = new AccessToken("expired", Instant.EPOCH.plusSeconds(expirySeconds));
        var fresh = new AccessToken("fresh", Instant.EPOCH.plusSeconds(120));
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(auth.issue(member)).thenAnswer(invocation -> {
            started.countDown();
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
            return expired;
        }).thenReturn(fresh);
        var issuer = new FutureTask<>(() -> tokens.get(member));
        var follower = new FutureTask<>(() -> tokens.get(member));
        var issuerThread = new Thread(issuer, "kiwoom-expiry-issuer");
        var followerThread = new Thread(follower, "kiwoom-expiry-follower");

        try {
            // when
            issuerThread.start();
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            followerThread.start();
            long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (followerThread.getState() != Thread.State.WAITING && !follower.isDone()
                    && System.nanoTime() < limit) {
                Thread.sleep(1);
            }
            assertThat(followerThread.getState()).isEqualTo(Thread.State.WAITING);
            release.countDown();

            // then
            for (var result : java.util.List.of(issuer, follower)) {
                assertThatThrownBy(() -> result.get(5, TimeUnit.SECONDS)).hasCauseInstanceOf(KiwoomException.class)
                        .cause().isInstanceOfSatisfying(KiwoomException.class,
                                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.KIWOOM_UPSTREAM_ERROR));
            }
            verify(auth).issue(member);
            assertThat(tokens.get(member)).isSameAs(fresh);
            verify(auth, times(2)).issue(member);
        } finally {
            release.countDown();
            issuerThread.join(5000);
            followerThread.join(5000);
        }
    }

    @Test
    void successfulRevocationRemovesTheCachedToken() {
        var fresh = new AccessToken("fresh", Instant.MAX);
        when(auth.issue(credential)).thenReturn(first, fresh);
        assertThat(tokens.get(credential)).isSameAs(first);

        tokens.revoke(credential);

        verify(auth).revoke(credential, first);
        assertThat(tokens.get(credential)).isSameAs(fresh);
    }
}
