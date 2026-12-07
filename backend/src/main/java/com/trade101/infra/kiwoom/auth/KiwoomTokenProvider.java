package com.trade101.infra.kiwoom.auth;

import com.trade101.global.error.ErrorCode;
import com.trade101.global.time.CollectionDeadline;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public final class KiwoomTokenProvider {
    private static final Duration REFRESH_MARGIN = Duration.ofSeconds(60);

    private static final class AppState {
        private AccessToken current;
        private CompletableFuture<AccessToken> issuance;
    }

    private final ConcurrentMap<String, AppState> states = new ConcurrentHashMap<>();
    private final KiwoomAuthApi auth;
    private final Clock clock;

    @Autowired
    public KiwoomTokenProvider(KiwoomAuthApi auth) {
        this(auth, Clock.systemUTC());
    }

    public KiwoomTokenProvider(KiwoomAuthApi auth, Clock clock) {
        this.auth = auth;
        this.clock = clock;
    }

    public AccessToken get(KiwoomCredential credential) {
        return get(credential, null);
    }

    public AccessToken get(KiwoomCredential credential, CollectionDeadline deadline) {
        if (deadline != null && deadline.expired()) {
            throw KiwoomException.upstream();
        }
        var state = states.computeIfAbsent(credential.appKey(), ignored -> new AppState());
        CompletableFuture<AccessToken> issuance;
        boolean leader;
        synchronized (state) {
            if (state.current != null && state.current.expiresAt().isAfter(clock.instant().plus(REFRESH_MARGIN))) {
                return state.current;
            }
            leader = state.issuance == null;
            if (leader) {
                state.issuance = new CompletableFuture<>();
            }
            issuance = state.issuance;
        }

        if (!leader) {
            return await(issuance, deadline);
        }

        try {
            var token = deadline == null ? auth.issue(credential) : auth.issue(credential, deadline);
            synchronized (state) {
                state.current = token;
                issuance.complete(token);
                state.issuance = null;
            }
            return token;
        } catch (RuntimeException | Error failure) {
            synchronized (state) {
                issuance.completeExceptionally(failure);
                state.issuance = null;
            }
            throw failure;
        }
    }

    public void invalidate(KiwoomCredential credential, AccessToken used) {
        var state = states.get(credential.appKey());
        if (state == null) {
            return;
        }
        synchronized (state) {
            // Object identity distinguishes issuances even if Kiwoom returns identical token data.
            if (state.current == used) {
                state.current = null;
            }
        }
    }

    public void revoke(KiwoomCredential credential) {
        var state = states.get(credential.appKey());
        if (state == null) {
            return;
        }
        AccessToken target;
        synchronized (state) {
            target = state.current;
        }
        if (target == null) {
            return;
        }
        try {
            auth.revoke(credential, target);
        } catch (KiwoomException failure) {
            if (failure.isInvalidToken() || failure.getErrorCode() == ErrorCode.KIWOOM_REVOCATION_UNCONFIRMED) {
                invalidate(credential, target);
            }
            throw failure;
        }
        invalidate(credential, target);
    }

    private static AccessToken await(CompletableFuture<AccessToken> issuance, CollectionDeadline deadline) {
        try {
            if (deadline == null) {
                return issuance.join();
            }
            return issuance.get(deadline.remainingNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw KiwoomException.upstream();
        } catch (TimeoutException failure) {
            throw KiwoomException.upstream();
        } catch (CompletionException | ExecutionException failure) {
            if (failure.getCause() instanceof RuntimeException original) {
                throw original;
            }
            if (failure.getCause() instanceof Error original) {
                throw original;
            }
            throw KiwoomException.upstream();
        }
    }
}
