package com.trade101.global.sse;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/** 서버의 회원 인증 결과에서 검증된 회원 ID를 제공한다. */
public interface SseMemberIdentity {
    OptionalLong authenticatedMember(HttpServletRequest request);

    default Optional<Owner> authenticatedOwner(HttpServletRequest request) {
        var member = authenticatedMember(request);
        if (member.isEmpty() || member.getAsLong() <= 0) {
            return Optional.empty();
        }
        var session = request.getSession(false);
        return Optional.of(new Owner(member.getAsLong(), session == null ? "" : session.getId()));
    }

    default BooleanSupplier streamAuthorization(HttpServletRequest request) {
        return () -> true;
    }

    enum Decision { WRITE, DISCARD, CLOSE }

    interface StreamAuthorization extends BooleanSupplier {
        default Decision beforeWrite(BooleanSupplier current) {
            if (!getAsBoolean()) {
                return Decision.CLOSE;
            }
            return current.getAsBoolean() ? Decision.WRITE : Decision.DISCARD;
        }
    }

    record Owner(long memberId, String loginId) {
        public Owner {
            if (memberId <= 0) {
                throw new IllegalArgumentException("Positive member ID required");
            }
            Objects.requireNonNull(loginId);
        }

        @Override
        public String toString() {
            return "SseMemberIdentity.Owner[REDACTED]";
        }
    }
}
