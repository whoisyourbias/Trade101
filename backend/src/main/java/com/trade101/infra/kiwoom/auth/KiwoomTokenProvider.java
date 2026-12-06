package com.trade101.infra.kiwoom.auth;

import com.trade101.global.error.ErrorCode;
import com.trade101.infra.kiwoom.auth.KiwoomAuthApi.AccessToken;
import com.trade101.infra.kiwoom.error.KiwoomException;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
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
            return await(issuance);
        }

        try {
            var token = auth.issue(credential);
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

    private static AccessToken await(CompletableFuture<AccessToken> issuance) {
        try {
            return issuance.join();
        } catch (CompletionException failure) {
            if (failure.getCause() instanceof RuntimeException original) {
                throw original;
            }
            if (failure.getCause() instanceof Error original) {
                throw original;
            }
            throw failure;
        }
    }
}
